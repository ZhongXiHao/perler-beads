package com.cshlands.perler_beads.api.pattern;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * 热门图纸榜：{@code rank:pattern:hot} → ZSET，member 是图纸 id，score 是热门分数。
 * <pre>
 * 热度 = 收藏数 + 2 × 被引用数
 * 分数 = log10(max(热度, 1)) + 首次发布时间（秒） / 45000
 * </pre>
 * 分数只由 pattern 一行的字段算出来，用 ZADD 写绝对值：重复执行结果一样，Redis 的数据丢了也能只扫 pattern 表重建。
 * 只有已发布、未删除的图纸在榜上。所有方法的失败都只记日志，不影响收藏、发帖、删除等调用方的结果。
 */
@Component
@RequiredArgsConstructor
class PatternHotRank {
    private static final Logger log = LoggerFactory.getLogger(PatternHotRank.class);

    static final String HOT_RANK_KEY = "rank:pattern:hot";
    /** 榜单最多保留几个图纸。 */
    static final int MAX_SIZE = 1000;

    private final PatternMapper patternMapper;
    private final StringRedisTemplate stringRedisTemplate;

    static double calculateScore(PatternRow pattern) {
        long heat = pattern.favorites() + 2L * pattern.refCount();
        // 已发布的图纸都有 publish_time（发布时写入，旧数据用 create_time 回填）；
        // 直接用 SQL 插入的已发布图纸（测试、手工数据）没有，退回到创建时间，不让一张图纸的数据问题弄坏整个榜单
        Instant publishedAt = pattern.publishTime() != null ? pattern.publishTime() : pattern.createTime();
        return Math.log10(Math.max(heat, 1)) + publishedAt.getEpochSecond() / 45000.0;
    }

    /**
     * 重新计算并写入图纸的热门分数。图纸不存在、已删除或不是已发布（草稿、平台下架）时从榜单移除而不是写入：
     * 删帖释放引用、取消收藏都不看图纸状态，不检查的话会把撤回的草稿重新加回榜单。
     */
    void addOrUpdatePatternScore(long patternId) {
        try {
            PatternRow pattern = patternMapper.selectPatternById(patternId);
            if (pattern == null || pattern.deleted() != 0 || pattern.status() != PatternStatus.PUBLISHED) {
                stringRedisTemplate.opsForZSet().remove(HOT_RANK_KEY, String.valueOf(patternId));
                return;
            }
            stringRedisTemplate.opsForZSet().add(HOT_RANK_KEY, String.valueOf(patternId), calculateScore(pattern));
            // 按分数从低到高删到倒数第 MAX_SIZE + 1 个，只留分数最高的 MAX_SIZE 个
            stringRedisTemplate.opsForZSet().removeRange(HOT_RANK_KEY, 0, -(MAX_SIZE + 1));
        } catch (RuntimeException e) {
            log.warn("更新图纸 {} 的热门分数失败", patternId, e);
        }
    }

    /** 图纸删除（以后还有撤回、平台下架）后从榜单移除。失败只记日志：图纸已经删了，不能让接口返回 500。 */
    void deletePatternScore(long patternId) {
        try {
            stringRedisTemplate.opsForZSet().remove(HOT_RANK_KEY, String.valueOf(patternId));
        } catch (RuntimeException e) {
            log.warn("从热门榜移除图纸 {} 失败", patternId, e);
        }
    }

    /** 按分数倒序取一页图纸 id；超出范围时返回空列表。 */
    List<Long> getHotPatternIds(int offset, int limit) {
        Set<String> ids = stringRedisTemplate.opsForZSet().reverseRange(HOT_RANK_KEY, offset, offset + limit - 1);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return ids.stream().map(Long::valueOf).toList();
    }

    /** 榜单里的图纸数。 */
    long getHotPatternCount() {
        Long count = stringRedisTemplate.opsForZSet().zCard(HOT_RANK_KEY);
        return count != null ? count : 0;
    }
}
