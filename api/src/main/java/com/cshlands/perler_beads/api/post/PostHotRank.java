package com.cshlands.perler_beads.api.post;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * 热门帖子榜：{@code rank:post:hot} → ZSET，member 是帖子 id，score 是热门分数。
 * <pre>
 * 热度 = 点赞数 + 2 × 评论人数（不含帖子作者）
 * 分数 = log10(热度 + 1) + 发帖时间（秒） / 45000
 * </pre>
 * 分数由 MySQL 里的计数算出来，用 ZADD 写绝对值：重复执行结果一样，Redis 的数据丢了也能重建。
 * 时间项在发帖时就固定了，分数不随时间变化，只在点赞、评论变化后重新算。
 */
@Component
@RequiredArgsConstructor
class PostHotRank {
    private static final Logger log = LoggerFactory.getLogger(PostHotRank.class);

    private final PostMapper postMapper;
    private final CommentMapper commentMapper;
    private final StringRedisTemplate stringRedisTemplate;

    static final String HOT_RANK_KEY = "rank:post:hot";
    /** 榜单最多保留几个帖子。 */
    static final int MAX_SIZE = 1000;

    private double calculateScore(PostRow post) {
        long commenters = commentMapper.countCommenters(post.id(), post.userId());
        long heat = post.liked() + 2 * commenters;
        // + 1 而不是 max(热度, 1)：热度 0 和 1 都算成 0 的话，第一个赞对排名没有任何作用
        return Math.log10(heat + 1) + post.createTime().getEpochSecond() / 45000.0;
    }

    /** 重新计算并写入帖子的热门分数。帖子不存在或已删除时不写；任何失败只记日志，不影响调用方。 */
    void addOrUpdatePostScore(long postId) {
        try {
            PostRow post = postMapper.selectById(postId);
            if (post == null || post.deleted() != 0) {
                return;
            }
            stringRedisTemplate.opsForZSet().add(HOT_RANK_KEY, String.valueOf(postId), calculateScore(post));
            // 按分数从低到高删到倒数第 MAX_SIZE + 1 个，只留分数最高的 MAX_SIZE 个
            stringRedisTemplate.opsForZSet().removeRange(HOT_RANK_KEY, 0, -(MAX_SIZE + 1));
        } catch (RuntimeException e) {
            log.warn("更新帖子 {} 的热门分数失败", postId, e);
        }
    }

    /** 删帖后从榜单移除。 */
    void deletePostScore(long postId) {
        stringRedisTemplate.opsForZSet().remove(HOT_RANK_KEY, String.valueOf(postId));
    }

    /** 按分数倒序取一页帖子 id；超出范围时返回空列表。 */
    List<Long> getHotPostIds(int offset, int limit) {
        Set<String> ids = stringRedisTemplate.opsForZSet().reverseRange(HOT_RANK_KEY, offset, offset + limit - 1);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return ids.stream().map(Long::valueOf).toList();
    }

    /** 榜单里的帖子数。 */
    long getHotPostCount() {
        Long count = stringRedisTemplate.opsForZSet().zCard(HOT_RANK_KEY);
        return count != null ? count : 0;
    }
}
