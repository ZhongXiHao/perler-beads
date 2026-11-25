package com.cshlands.perler_beads.api.common.auth;

import java.time.Duration;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 登录态存取：{@code login:token:{token}} → Hash（{@link LoginUser} 的字段），滑动过期。
 * <p>
 * 拦截器和 user 模块都通过这里读写，key 格式和过期时间只在这一处定义。
 */
@Component
public class LoginSessions {

    static final String TOKEN_KEY_PREFIX = "login:token:";
    /** 登录态有效期；每次带 token 的请求都会重新计时。 */
    static final Duration TOKEN_TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redis;

    public LoginSessions(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 创建登录态，返回 token。 */
    public String create(LoginUser user) {
        String token = UUID.randomUUID().toString().replace("-", "");
        String key = TOKEN_KEY_PREFIX + token;
        // 写 Hash 和设过期放在一个事务里，避免中间失败留下永不过期的 key
        redis.execute(new SessionCallback<Object>() {
            @Override
            @SuppressWarnings({"unchecked", "rawtypes"})
            public Object execute(RedisOperations ops) throws DataAccessException {
                ops.multi();
                ops.opsForHash().putAll(key, user.toHash());
                ops.expire(key, TOKEN_TTL);
                return ops.exec();
            }
        });
        return token;
    }

    /** 读取登录态并续期；token 无效时返回 null。 */
    LoginUser touch(String token) {
        String key = TOKEN_KEY_PREFIX + token;
        LoginUser user = LoginUser.fromHash(redis.opsForHash().entries(key));
        if (user != null) {
            redis.expire(key, TOKEN_TTL);
        }
        return user;
    }

    /** 删除登录态。 */
    public void remove(String token) {
        redis.delete(TOKEN_KEY_PREFIX + token);
    }
}
