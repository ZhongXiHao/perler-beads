package com.cshlands.perler_beads.api.common.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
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
    /**
     * perler.cache.enabled：第 9 天压测时关掉，用同一份代码对比加缓存前后。
     */
    private final boolean enabled;
    private static final String LOCK_PREFIX = "lock:";
    private static final Duration LOCK_TTL = Duration.ofSeconds(10);
    private static final int MAX_LOCK_RETRIES = 20;
    private static final Duration LOCK_RETRY_DELAY = Duration.ofMillis(50);
    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT;

    static {
        RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>();
        RELEASE_LOCK_SCRIPT.setLocation(new ClassPathResource("unlock.lua"));
        RELEASE_LOCK_SCRIPT.setResultType(Long.class);
    }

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

        Hit<T> hit;
        try {
            hit = readCache(key, codec);
            if (hit != null) {
                return hit.value();   // 命中，可能是 null（空值标记）
            }
        } catch (RuntimeException e) {
            log.warn("读缓存失败，key={}", key, e);
            return loader.get();   // 读缓存失败，直接查库
        }

        for (int i = 0; i < MAX_LOCK_RETRIES; i++) {
            String lockKey = LOCK_PREFIX + key;
            String token = UUID.randomUUID().toString();
            if (tryLock(lockKey, token)) {
                // 拿到锁了，查库并写回缓存。
                try{
                    try {
                        // 再查一次缓存，防止其他线程已经写回了
                        hit = readCache(key, codec);
                        if (hit != null) {
                            return hit.value();   // 命中，可能是 null（空值标记）
                        }
                    } catch (RuntimeException e){
                        log.warn("持锁后读缓存失败，当作没命中，key={}", key, e);
                    }
                    // 没命中或抛异常，调用 loader 查库并写回缓存。loader 的异常没有被 catch，原样抛出给调用方。
                    T value = loader.get();
                    // 写回缓存，失败只记日志
                    writeCache(key, ttl, jitter, codec, value);
                    return value;
                }
                finally {
                    unlock(lockKey, token);
                }
            } else {
                // 没拿到锁，等一会再重试
                try {
                    Thread.sleep(LOCK_RETRY_DELAY);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return loader.get();   // 等锁被中断，直接查库
                }
                // 醒来后再查一次缓存，防止其他线程已经写回了
                try {
                    hit = readCache(key, codec);
                    if (hit != null) {
                        return hit.value();   // 命中，可能是 null（空值标记）
                    }
                } catch (RuntimeException e) {
                    log.warn("读缓存失败，key={}", key, e);
                    return loader.get();   // 读缓存失败，直接查库
                }
            }
        }
        // 20 次都没拿到锁，直接查库并返回结果，不写缓存
        return loader.get();
    }

    private <T> void writeCache(String key, Duration ttl, Duration jitter, CacheCodec<T> codec, T value) {
        byte[] encoded;
        Duration effectiveTtl = value == null ? withJitter(NULL_TTL, NULL_TTL_JITTER) : withJitter(ttl, jitter);
        try{
            encoded = value == null ? NULL_MARKER : codec.encode(value);
        } catch (RuntimeException e) {
            log.warn("缓存数据编码失败，key={}", key, e);
            return;   // 编码失败不写缓存
        }
        try {
            redis.opsForValue().set(key, encoded, effectiveTtl);
        } catch (RuntimeException e) {
            log.warn("写缓存失败，key={}", key, e);
        }
    }

    /**
     * 拿锁删除缓存，失败只记日志（调用时数据库已经改完，不能让接口 500）。
     * <p>
     * 开关关闭时也删：关着缓存跑过写操作再打开，缓存里会是写之前的旧数据。
     */
    public void evict(String... keys) {
        List<String> keyList = List.of(keys);   // 不用 Set.of：重复的 key 会抛 IllegalArgumentException
        for (String key : keyList) {
            String token = UUID.randomUUID().toString();
            deleteKey(key, token);
        }
    }

    private void deleteKey(String key, String token) {
        String lockKey = LOCK_PREFIX + key;
        for (int i = 0; i < MAX_LOCK_RETRIES; i++) {
            if (tryLock(lockKey, token)) {
                try {
                    redis.delete(key);
                    return; // 删除成功
                } catch (RuntimeException e) {
                    log.warn("删除缓存失败，key={}", key, e);
                } finally {
                    unlock(lockKey, token);
                }
                // 抛异常时，不再重试，直接返回
                return;
            }
            else {
                // 没拿到锁，等一会再重试
                try {
                    Thread.sleep(LOCK_RETRY_DELAY);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    log.warn("删除缓存时等待锁被中断，key={}", key, e);
                }
            }
        }
        log.warn("等锁超时或被中断，不拿锁直接删除，key={}", key);
        try {
            redis.delete(key);
        } catch (RuntimeException e) {
            log.warn("删除缓存失败，key={}", key, e);
        }

    }

    /** ttl + 0~jitter（含两端）。nextLong 的上限不能是 0，所以 +1；精度到毫秒，Redis 的过期时间最多也只到毫秒。 */
    private static Duration withJitter(Duration ttl, Duration jitter) {
        return ttl.plusMillis(ThreadLocalRandom.current().nextLong(jitter.toMillis() + 1));
    }

    private boolean tryLock(String lockKey, String token) {
        Boolean success = null;
        try {
            success = redis.opsForValue().setIfAbsent(lockKey, token.getBytes(StandardCharsets.UTF_8), LOCK_TTL);
        } catch (RuntimeException e) {
            log.warn("获取锁失败，key={}", lockKey, e);
        }
        return Boolean.TRUE.equals(success);
    }

    private void unlock(String lockKey, String token) {
        try {
            redis.execute(RELEASE_LOCK_SCRIPT, List.of(lockKey), (Object) token.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            log.warn("释放锁失败，key={}", lockKey, e);
        }
    }

    /**
     * 读一次缓存，不查库。
     * 返回 null 表示没命中（包括数据解码失败）；返回 Hit 表示命中，hit.value() 可能是 null。
     * Redis 的异常不在这里处理，由调用方决定是直接查库还是继续等。
     */
    private <T> Hit<T> readCache(String key, CacheCodec<T> codec) {
        byte[] bytes = redis.opsForValue().get(key);
        if (bytes == null) {
            return null;                              // 没命中
        }
        if (bytes.length == 0) {
            return new Hit<>(null);                   // 空值标记
        }
        try {
            return new Hit<>(codec.decode(bytes));
        } catch (RuntimeException e) {
            log.warn("缓存数据解码失败，当作没命中，key={}", key, e);
            return null;
        }
    }

    /**
     * 命中时的结果。value 为 null 表示命中了空值标记（数据不存在）。
     */
    private record Hit<T>(T value) {
    }

}
