package com.cshlands.perler_beads.api.user;

import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import com.cshlands.perler_beads.api.common.transaction.AfterCommit;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
class FollowService {
    private static final Logger log = LoggerFactory.getLogger(FollowService.class);

    private final FollowMapper followMapper;
    private final UserMapper userMapper;
    private final StringRedisTemplate redis;
    private final UserService userService;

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
        long viewerId = requireFollowTarget(followeeId);

        int inserted = followMapper.insert(viewerId, followeeId);
        if (inserted == 0) {
            // 已关注，幂等返回被关注用户的粉丝数。无需删除缓存，因为关注数没有变化。
            return new FansVO(true, fanCount(followeeId));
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
        return new FansVO(true, fanCount(followeeId));
    }

    /**
     * 取关用户，幂等：本来就没关注也返回成功。
     * <p>
     * 以 DELETE 的影响行数决定要不要减计数，两个相同的请求并发时只有一个影响 1 行。
     * 减计数带 {@code > 0}（UNSIGNED 不能减成负数），影响 0 行说明计数已经漂移，只记日志：
     * 关注关系已经删掉了，不能因为冗余计数不对就让取关失败。
     *
     * @param followeeId 被取关用户的ID
     * @return 是否关注（固定 false）和对方最新的粉丝数
     */
    @Transactional
    FansVO unfollow(Long followeeId) {
        long viewerId = requireFollowTarget(followeeId);

        int deleted = followMapper.delete(viewerId, followeeId);
        if (deleted == 0) {
            // 本来就没关注，计数和缓存都不用动
            return new FansVO(false, fanCount(followeeId));
        }

        // 和关注一样按 user_id 从小到大更新，关注和取关交叉并发时也不会死锁
        if (viewerId < followeeId) {
            warnIfDrifted(userMapper.decrementFolloweeCount(viewerId), "followee", viewerId);
            warnIfDrifted(userMapper.decrementFanCount(followeeId), "fans", followeeId);
        } else {
            warnIfDrifted(userMapper.decrementFanCount(followeeId), "fans", followeeId);
            warnIfDrifted(userMapper.decrementFolloweeCount(viewerId), "followee", viewerId);
        }

        deleteCache(viewerId);
        return new FansVO(false, fanCount(followeeId));
    }

    /**
     * userId 关注的人，最近关注的在前；followed 是当前访问者（可能匿名）是否关注了列表里的人。
     * 用户不存在时 404：返回空列表会让前端以为这个人没关注任何人。
     */
    PageResult<UserFollowedVO> getFollowedUsers(Long userId, PageQuery query) {
        if (!userMapper.existsById(userId)) {
            throw new BizException(UserErrorCode.USER_NOT_FOUND);
        }

        List<Long> followeeIds = followMapper.selectFolloweeIds(userId, query.offset(), query.size());
        int total = followMapper.countFollowees(userId);
        if (followeeIds.isEmpty()) {
            return new PageResult<>(List.of(), total);
        }

        Map<Long, UserVO> users = requireUsers(followeeIds);
        LoginUser viewer = UserHolder.get();
        // 本页的 followed 一次 IN 查询查完。列表里出现访问者自己时，他不会关注自己，结果自然是 false
        Set<Long> followedIds = viewer == null ? Set.of() : filterFollowed(viewer.id(), followeeIds);

        List<UserFollowedVO> items = followeeIds.stream()   // 按 SQL 的顺序：getBriefByIds 返回的是 Map
                .map(users::get)
                .map(user -> new UserFollowedVO(user.id(), user.nickName(), user.icon(), followedIds.contains(user.id())))
                .toList();
        return new PageResult<>(items, total);
    }

    /**
     * userId 的粉丝，最近关注的在前；followed 和关注列表一样，是当前访问者（可能匿名）是否关注了列表里的人，
     * 不是「列表里的人是否关注了访问者」。用户不存在时 404：返回空列表会让前端以为这个人没粉丝。
     */
    PageResult<UserFollowedVO> getFans(Long userId, PageQuery query) {
        if (!userMapper.existsById(userId)) {
            throw new BizException(UserErrorCode.USER_NOT_FOUND);
        }

        List<Long> fanIds = followMapper.selectFanIds(userId, query.offset(), query.size());
        int total = followMapper.countFans(userId);
        if (fanIds.isEmpty()) {
            return new PageResult<>(List.of(), total);
        }

        Map<Long, UserVO> users = requireUsers(fanIds);
        LoginUser viewer = UserHolder.get();
        // 和关注列表用同一个查询：访问者关注了本页的哪些人
        Set<Long> followedIds = viewer == null ? Set.of() : filterFollowed(viewer.id(), fanIds);

        List<UserFollowedVO> items = fanIds.stream()
                .map(users::get)
                .map(user -> new UserFollowedVO(user.id(), user.nickName(), user.icon(), followedIds.contains(user.id())))
                .toList();
        return new PageResult<>(items, total);
    }

    /**
     * candidateIds 中 userId 关注了的那些人，一次 IN 查询。传入空集合直接返回空集合，避免生成非法的 IN ()。
     * <p>
     * 读 Feed 时要用它过滤已取关的作者，到时改成 public（见接口文档：需要其他模块提供的方法）。
     */
    Set<Long> filterFollowed(long userId, Collection<Long> candidateIds) {
        if (candidateIds == null || candidateIds.isEmpty()) {
            return Set.of();
        }
        return followMapper.selectFollowedIn(userId, candidateIds);
    }

    private Map<Long, UserVO> requireUsers(Collection<Long> userIds) {
        Set<Long> ids = new HashSet<>(userIds);
        Map<Long, UserVO> users = userService.getBriefByIds(ids);
        if (users.size() != ids.size()) {
            Set<Long> missing = new HashSet<>(ids);
            missing.removeAll(users.keySet());
            throw new IllegalStateException("用户信息缺失，userIds=" + missing);
        }
        return users;
    }

    /** 关注、取关共用的检查，返回当前用户 id。先判断是不是自己（不用查库），再判断对方是否存在。 */
    private long requireFollowTarget(Long followeeId) {
        long viewerId = UserHolder.require().id();
        if (followeeId.equals(viewerId)) {
            throw new BizException(UserErrorCode.USER_FOLLOW_SELF);
        }
        if (!userMapper.existsById(followeeId)) {
            throw new BizException(UserErrorCode.USER_NOT_FOUND);
        }
        return viewerId;
    }

    /** 对方最新的粉丝数。每个用户注册时都建了 user_info，查不到说明数据坏了。 */
    private int fanCount(Long userId) {
        Integer fans = userMapper.countFans(userId);
        if (fans == null) {
            throw new IllegalStateException("用户 " + userId + " 的 user_info 不存在");
        }
        return fans;
    }

    /** 计数减 1 影响 0 行：计数已经是 0（和关注关系对不上），或者 user_info 缺行。只记日志，不回滚取关。 */
    private static void warnIfDrifted(int rows, String column, long userId) {
        if (rows != 1) {
            log.warn("取关时 user_info.{} 没有减 1，计数可能已漂移：userId={}，影响行数={}", column, userId, rows);
        }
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
