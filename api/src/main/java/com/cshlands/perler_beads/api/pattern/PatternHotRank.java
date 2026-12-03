package com.cshlands.perler_beads.api.pattern;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 热门图纸榜：{@code rank:pattern:hot} → ZSET，member 是图纸 id，score 是热门分数。
 * <pre>
 * 热度 = 收藏数 + 2 × 被引用数
 * 分数 = log10(热度 + 1) + 首次发布时间（秒） / 45000
 * </pre>
 * 分数只由 pattern 一行的字段算出来，用 ZADD 写绝对值：重复执行结果一样，Redis 的数据丢了也能只扫 pattern 表重建。
 * 只有已发布、未删除的图纸在榜上。写榜单的方法失败都只记日志，不影响收藏、发帖、删除等调用方的结果。
 * <p>
 * 启动时（{@link ApplicationRunner}）发现 key 不存在就从 pattern 表重建。
 */
@Component
@RequiredArgsConstructor
class PatternHotRank implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(PatternHotRank.class);

    static final String HOT_RANK_KEY = "rank:pattern:hot";
    /** 榜单最多保留几个图纸。 */
    static final int MAX_SIZE = 1000;
    /** 重建时每批扫描几张图纸。 */
    static final int REBUILD_BATCH_SIZE = 500;

    private final PatternMapper patternMapper;
    private final StringRedisTemplate stringRedisTemplate;

    static double calculateScore(PatternRow pattern) {
        return calculateScore(pattern.favorites(), pattern.refCount(), pattern.publishTime(), pattern.createTime());
    }

    static double calculateScore(PatternScoreRow pattern) {
        return calculateScore(pattern.favorites(), pattern.refCount(), pattern.publishTime(), pattern.createTime());
    }

    private static double calculateScore(long favorites, long refCount, Instant publishTime, Instant createTime) {
        long heat = favorites + 2L * refCount;
        // 已发布的图纸都有 publish_time（发布时写入，旧数据用 create_time 回填）；
        // 直接用 SQL 插入的已发布图纸（测试、手工数据）没有，退回到创建时间，不让一张图纸的数据问题弄坏整个榜单
        Instant publishedAt = publishTime != null ? publishTime : createTime;
        // + 1 而不是 max(热度, 1)：热度 0 和 1 都算成 0 的话，第一次收藏对排名没有任何作用
        return Math.log10(heat + 1) + publishedAt.getEpochSecond() / 45000.0;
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

    /** 图纸删除后从榜单移除。失败只记日志：图纸已经删了，不能让接口返回 500。 */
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

    @Override
    public void run(ApplicationArguments args) {
        rebuildIfMissing();
    }

    /**
     * key 不存在时从 pattern 表重建：按 id 分批扫描已发布、未删除的图纸，用同一个算分方法，每批一条 ZADD，
     * 写完裁剪到 {@link #MAX_SIZE} 个，内存里最多一批。key 存在时什么都不做。
     * <p>
     * 不先 DELETE：key 本来就不存在，删了反而可能清掉重建期间别的请求写入的分数。重建期间并发的收藏等
     * 可能被这一批里读到的旧分数覆盖，下一次互动就会纠正，和「分数可能短暂偏旧」一样接受。
     * 已发布的图纸一张都没有时 ZADD 不会建出 key，下次启动会再扫一次，代价很小。
     * 失败只记日志，不让应用启动失败（没有榜单时热门列表为空，收藏、发布等照样会写入）。
     *
     * @return 是否执行了重建
     */
    boolean rebuildIfMissing() {
        try {
            if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(HOT_RANK_KEY))) {
                return false;
            }
            long afterId = 0;
            int scanned = 0;
            while (true) {
                List<PatternScoreRow> batch =
                        patternMapper.selectScoreRowsAfter(PatternStatus.PUBLISHED, afterId, REBUILD_BATCH_SIZE);
                if (batch.isEmpty()) {
                    break;
                }
                Set<TypedTuple<String>> tuples = batch.stream()
                        .map(row -> TypedTuple.of(String.valueOf(row.id()), calculateScore(row)))
                        .collect(Collectors.toSet());
                stringRedisTemplate.opsForZSet().add(HOT_RANK_KEY, tuples);
                stringRedisTemplate.opsForZSet().removeRange(HOT_RANK_KEY, 0, -(MAX_SIZE + 1));
                scanned += batch.size();
                afterId = batch.getLast().id();
                if (batch.size() < REBUILD_BATCH_SIZE) {
                    break;
                }
            }
            log.info("热门图纸榜 {} 不存在，已从 pattern 表重建，扫描了 {} 张已发布的图纸", HOT_RANK_KEY, scanned);
            return true;
        } catch (RuntimeException e) {
            log.warn("重建热门图纸榜失败", e);
            return false;
        }
    }
}
