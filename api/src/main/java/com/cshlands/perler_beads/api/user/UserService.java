package com.cshlands.perler_beads.api.user;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    static final String CODE_KEY_PREFIX = "login:code:";
    static final Duration CODE_TTL = Duration.ofMinutes(2);
    private static final String NICK_NAME_PREFIX = "豆友_";

    private final SecureRandom random = new SecureRandom();

    private final UserMapper userMapper;
    private final StringRedisTemplate redis;
    private final LoginSessions sessions;
    private final TransactionTemplate tx;
    private final FollowMapper followMapper;

    UserService(UserMapper userMapper, StringRedisTemplate redis, LoginSessions sessions, TransactionTemplate tx, FollowMapper followMapper) {
        this.userMapper = userMapper;
        this.redis = redis;
        this.sessions = sessions;
        this.tx = tx;
        this.followMapper = followMapper;
    }

    /** 获取用户公开信息（昵称、头像、简介、粉丝数、关注数），并标记当前登录用户是否已关注。 */
    UserInfoVO getInfo(Long userId) {
        UserInfoRow info = userMapper.selectInfoById(userId);
        if (info == null) {
            throw new BizException(UserErrorCode.USER_NOT_FOUND);
        }

        // user_info 不存在，可能是数据出了问题或者在插入 user 时没插入 user_info。
        if (info.infoUserId() == null) {
            throw new IllegalStateException("用户 " + userId + " 的 user_info 不存在。");
        }

        boolean followed = false;
        LoginUser viewer = UserHolder.get();
        // 匿名或者自己访问时，followed 永远 false
        if (viewer != null && !Objects.equals(viewer.id(), userId)) {
            followed = followMapper.isFollowed(viewer.id(), userId);
        }
        return UserInfoVO.fromRow(info, followed);
    }

    /**
     * 生成验证码存进 Redis。第一期不接短信服务，验证码打到日志里。
     * TODO 第 7 天限流：同一手机号 60 秒内只能发一次。
     */
    void sendCode(String phone) {
        String code = String.format("%06d", random.nextInt(1_000_000));
        redis.opsForValue().set(CODE_KEY_PREFIX + phone, code, CODE_TTL);
        log.info("[开发] 登录验证码 phone={} code={}", phone, code);
    }

    /**
     * 校验验证码，手机号未注册时自动注册，返回 token。
     * TODO 第 7 天限流：限制同一手机号的校验次数，防止暴力枚举 6 位验证码。
     */
    String login(String phone, String code) {
        String codeKey = CODE_KEY_PREFIX + phone;
        String expected = redis.opsForValue().get(codeKey);
        if (expected == null || !expected.equals(code)) {
            throw new BizException(UserErrorCode.USER_CODE_INVALID);
        }
        // 验证码只能用一次
        redis.delete(codeKey);

        User user = userMapper.selectByPhone(phone);
        if (user == null) {
            user = register(phone);
        }
        return sessions.create(toLoginUser(user));
    }

    void logout(String token) {
        sessions.remove(token);
    }

    /**
     * 新建 user 和 user_info，两条插入在同一个事务里。
     * <p>
     * 用 TransactionTemplate 而不是在这里加 @Transactional：这个方法是被 login 内部调用的，
     * 自调用不经过 Spring 代理，@Transactional 不会生效。
     * <p>
     * 同一手机号并发首次登录时，后插入的会撞上 uk_phone，此时直接查出先插入的那条。
     */
    private User register(String phone) {
        User user = new User();
        user.setPhone(phone);
        user.setNickName(NICK_NAME_PREFIX + phone.substring(phone.length() - 4));
        user.setIcon("");
        user.setRole(LoginUser.ROLE_USER);
        try {
            tx.executeWithoutResult(status -> {
                userMapper.insert(user);
                userMapper.insertInfo(user.getId());
            });
            return user;
        } catch (DuplicateKeyException e) {
            return userMapper.selectByPhone(phone);
        }
    }

    private static LoginUser toLoginUser(User user) {
        return new LoginUser(user.getId(), user.getNickName(), user.getIcon(), user.getRole());
    }

    /**
     * 按 id 批量查用户的公开信息（id、昵称、头像），供其他模块补全作者等信息，用一次 IN 查询避免 N+1。
     * <p>
     * 返回 id → 用户；查不到的 id 不在结果里，缺失怎么处理由调用方决定。
     * 传入空集合时直接返回空 Map：批量查询收到空输入不是错误，也避免生成非法的 IN ()。
     */
    public Map<Long, UserVO> getBriefByIds(Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectByIds(List.copyOf(new LinkedHashSet<>(userIds))).stream()
                .map(UserVO::fromUser)
                .collect(Collectors.toMap(UserVO::id, u -> u));
    }
}
