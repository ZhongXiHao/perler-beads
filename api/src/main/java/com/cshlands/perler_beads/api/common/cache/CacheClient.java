package com.cshlands.perler_beads.api.common.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * 旁路缓存的通用工具，约定见 docs/overview/后端规范/缓存.md。
 * <p>
 * 只认 key，不知道缓存的是什么：key 的拼法、TTL 由调用方（各模块）决定。
 * 缓存出错一律降级为直接调用 loader，记 warn，不让接口 500。
 */
@Component
public class CacheClient {
    private static final Logger log = LoggerFactory.getLogger(CacheClient.class);

    /** 空值标记：「不存在」也缓存，防穿透。正常数据编码后不会是空数组。 */
    private static final byte[] NULL_MARKER = new byte[0];
    private static final Duration NULL_TTL = Duration.ofMinutes(2);
    private static final Duration NULL_TTL_JITTER = Duration.ofSeconds(30);

    private final RedisTemplate<String, byte[]> redis;
    /** perler.cache.enabled：第 9 天压测时关掉，用同一份代码对比加缓存前后。 */
    private final boolean enabled;

    public CacheClient(RedisTemplate<String, byte[]> redis, @Value("${perler.cache.enabled:true}") boolean enabled) {
        this.redis = redis;
        this.enabled = enabled;
    }

    /**
     * 读缓存，没命中就调用 loader 加载并写回。loader 返回 null 表示「不存在」，写入空值标记（TTL 2 分钟 + 0~30 秒）。
     * <p>
     * 开关关闭或当前在事务里时直接调用 loader，不读也不写：事务里能读到自己未提交的数据，写进缓存后事务回滚，
     * 缓存里就是从来没存在过的数据。
     * <p>
     * loader 的异常原样抛出（不在 try 里）：它是数据库或业务的错误，不能当成缓存出错吞掉、再查一次库。
     *
     * @param ttl    正常数据的基础过期时间
     * @param jitter 在 ttl 上再随机加 0~jitter（含），防止同一批写入的 key 同时过期；可以是 0
     * @return 缓存或 loader 的结果，不存在时为 null
     */
    public <T> T get(String key, Duration ttl, Duration jitter, CacheCodec<T> codec, Supplier<T> loader) {
        if (!enabled || TransactionSynchronizationManager.isActualTransactionActive()) {
            return loader.get();
        }

        byte[] cached;
        try {
            cached = redis.opsForValue().get(key);
        } catch (RuntimeException e) {
            // Redis 读不了，写多半也写不了：直接查库，不再尝试写回
            log.warn("读取缓存失败，直接查库，key={}", key, e);
            return loader.get();
        }

        if (cached != null) {
            if (cached.length == 0) {
                return null;   // 空值标记
            }
            try {
                return codec.decode(cached);
            } catch (RuntimeException e) {
                // 缓存的格式变了或数据坏了：当作没命中，下面重新加载，SET 会覆盖坏数据
                log.warn("缓存数据解码失败，重新加载，key={}", key, e);
            }
        }

        T value = loader.get();
        try {
            if (value == null) {
                redis.opsForValue().set(key, NULL_MARKER, withJitter(NULL_TTL, NULL_TTL_JITTER));
            } else {
                redis.opsForValue().set(key, codec.encode(value), withJitter(ttl, jitter));
            }
        } catch (RuntimeException e) {
            log.warn("写入缓存失败，key={}", key, e);
        }
        return value;
    }

    /**
     * 删除缓存，失败只记日志（调用时数据库已经改完，不能让接口 500）。4b 改成拿锁删除。
     * <p>
     * 开关关闭时也删：关着缓存跑过写操作再打开，缓存里会是写之前的旧数据。
     */
    public void evict(String... keys) {
        List<String> keyList = List.of(keys);   // 不用 Set.of：重复的 key 会抛 IllegalArgumentException
        try {
            redis.delete(keyList);
        } catch (RuntimeException e) {
            log.warn("删除缓存失败，keys={}", keyList, e);
        }
    }

    /** ttl + 0~jitter（含两端）。nextLong 的上限不能是 0，所以 +1；精度到毫秒，Redis 的过期时间最多也只到毫秒。 */
    private static Duration withJitter(Duration ttl, Duration jitter) {
        return ttl.plusMillis(ThreadLocalRandom.current().nextLong(jitter.toMillis() + 1));
    }
}
