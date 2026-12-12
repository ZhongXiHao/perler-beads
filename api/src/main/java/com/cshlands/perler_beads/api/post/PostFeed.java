package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.user.FollowQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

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
}
