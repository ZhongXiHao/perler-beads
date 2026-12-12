package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.page.ScrollQuery;
import com.cshlands.perler_beads.api.user.FollowQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 关注 Feed 的收件箱（推模式）：{@code feed:{粉丝 id}} → ZSET，member 是 {@code post:{帖子 id}}，score 是发帖时间（毫秒）。
 * <p>
 * member 带类型前缀，以后图纸也进 Feed 时加 {@code pattern:{id}}，不用改已有数据。
 */
@Component
@RequiredArgsConstructor
class PostFeed {

    static final String FEED_KEY_PREFIX = "feed:";
    static final String POST_MEMBER_PREFIX = "post:";
    /** 每个收件箱只保留最新的多少条。 */
    static final int FEED_MAX_SIZE = 1000;

    private final FollowQuery followQuery;
    private final StringRedisTemplate redis;

    /**
     * 把帖子推送到作者所有粉丝的收件箱。在发帖事务提交之后调用（AfterCommit），那时只能读数据库，写数据库不会被提交。
     * <p>
     * 失败时抛异常，由 AfterCommit 记日志：帖子已经发出去了。收件箱没有重建，推送失败的粉丝在 Feed 里看不到这条帖子，
     * 只能去作者主页看，第一期接受；第 8 天换成 MQ 后由消息重试解决。
     */
    void pushToFans(long authorId, long postId, Instant createTime) {
        // 先查完粉丝再开 pipeline，查 MySQL 时不占着 Redis 连接
        List<Long> fanIds = followQuery.getFanIds(authorId);
        if (fanIds.isEmpty()) {
            return;
        }
        byte[] member = (POST_MEMBER_PREFIX + postId).getBytes(StandardCharsets.UTF_8);
        long score = createTime.toEpochMilli();
        redis.executePipelined((RedisCallback<Object>) connection -> {
            for (Long fanId : fanIds) {
                byte[] key = (FEED_KEY_PREFIX + fanId).getBytes(StandardCharsets.UTF_8);
                connection.zSetCommands().zAdd(key, score, member);
                // 按 score 从小到大的第 0 ~ 倒数第 1001 名删掉，剩最新的 1000 条
                connection.zSetCommands().zRemRange(key, 0, -(FEED_MAX_SIZE + 1));
            }
            return null;
        });
    }

    /**
     * 读 viewerId 收件箱的一页，最新的在前。minTime 和 nextOffset 是收件箱里的位置，所以按原始条目算，
     * 已删除、已取关的帖子也占位置，由调用方在这之后过滤。
     * <p>
     * 被过滤的条目不从收件箱移除：移除会让后面的条目往前移，下一页的 offset 就会跳过还没返回的帖子。
     */
    FeedPage readPage(long viewerId, ScrollQuery query) {
        Set<ZSetOperations.TypedTuple<String>> entries = redis.opsForZSet().reverseRangeByScoreWithScores(
                FEED_KEY_PREFIX + viewerId, 0, query.max(), query.offset(), query.size());
        if (entries == null || entries.isEmpty()) {
            return new FeedPage(List.of(), 0, 0);
        }

        long minTime = 0;
        int nextOffset = 0;   // 本页里 score 等于 minTime 的条数
        List<Long> postIds = new ArrayList<>(entries.size());
        for (ZSetOperations.TypedTuple<String> entry : entries) {
            long time = Objects.requireNonNull(entry.getScore()).longValue();
            if (time != minTime) {
                minTime = time;
                nextOffset = 0;
            }
            nextOffset++;

            // 只认 post:{id}，跳过以后可能加入的其他类型
            String member = Objects.requireNonNull(entry.getValue());
            if (member.startsWith(POST_MEMBER_PREFIX)) {
                postIds.add(Long.valueOf(member.substring(POST_MEMBER_PREFIX.length())));
            }
        }
        // 整页的 score 都等于本次的 max：之前的页跳过的也要算上，否则同一秒的帖子超过两页时会一直返回同一页
        if (minTime == query.max()) {
            nextOffset += query.offset();
        }
        return new FeedPage(postIds, minTime, nextOffset);
    }
}
