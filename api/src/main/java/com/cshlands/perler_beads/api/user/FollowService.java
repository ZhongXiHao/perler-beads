package com.cshlands.perler_beads.api.user;

import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
import com.cshlands.perler_beads.api.common.transaction.AfterCommit;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class FollowService {
    private final FollowMapper followMapper;
    private final UserMapper userMapper;
    private final StringRedisTemplate redis;

    /** 关注集合 follows:{userId}，是 MySQL 的缓存：关注、取关后删除，读时重建（见接口文档：共同关注）。 */
    static final String FOLLOW_CACHE_KEY_PREFIX = "follows:";

    /**
     * 关注用户
     *
     * @param followeeId 被关注用户的ID
     * @return 粉丝数
     */
    @Transactional
    FansVO follow(Long followeeId) {
        // 先判断是不是自己：不用查库
        long viewerId = UserHolder.require().id();
        if (followeeId.equals(viewerId)) {
            throw new BizException(UserErrorCode.USER_FOLLOW_SELF);
        }
        if (!userMapper.existsById(followeeId)) {
            throw new BizException(UserErrorCode.USER_NOT_FOUND);
        }

        int inserted = followMapper.insert(viewerId, followeeId);
        if (inserted == 0) {
            // 已关注，幂等返回被关注用户的粉丝数。无需删除缓存，因为关注数没有变化。
            return new FansVO(true, userMapper.countFans(followeeId));
        }

        // 两条计数按 user_id 从小到大更新，防止死锁。两人互相关注时，统一先锁 id 小的行。
        if (viewerId < followeeId) {
            requireOneRow(userMapper.incrementFolloweeCount(viewerId), viewerId);
            requireOneRow(userMapper.incrementFanCount(followeeId), followeeId);
        } else {
            requireOneRow(userMapper.incrementFanCount(followeeId), followeeId);
            requireOneRow(userMapper.incrementFolloweeCount(viewerId), viewerId);
        }

        // 删除自己的关注列表缓存
        deleteCache(viewerId);
        return new FansVO(true, userMapper.countFans(followeeId));
    }

    /** 判断影响行数是否为 1，不是则抛异常。用于更新计数的 UPDATE 语句，确保只更新了一行。*/
    private static void requireOneRow(int rows, long userId) {
        if (rows != 1) {
            throw new IllegalStateException("用户信息计数更新失败，userId=" + userId + "，影响行数=" + rows);
        }
    }

    /**
     * 事务提交后删除自己的关注集合。直接 DEL，不走 CacheClient.evict：重建不加锁（共同关注不是热点，
     * 并发重建写入的内容相同），删除时拿锁没有意义，只多一次 Redis 往返。
     */
    private void deleteCache(long viewerId) {
        String key = FOLLOW_CACHE_KEY_PREFIX + viewerId;
        AfterCommit.run("删除关注集合 " + key, () -> redis.delete(key));
    }
}
