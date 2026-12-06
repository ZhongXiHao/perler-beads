package com.cshlands.perler_beads.api.common.cache;

import lombok.Getter;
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
 * <p>
 * 每个可能失败的 Redis 动作都包成「不抛异常、只返回结果」的小方法（readQuietly、writeCache、deleteQuietly、
 * tryLock、unlock、sleepBeforeRetry），日志写在这些方法里；get 和 deleteKey 只剩流程本身。
 */
@Component
public class CacheClient {
    private static final Logger log = LoggerFactory.getLogger(CacheClient.class);

    /** 空值标记：「不存在」也缓存，防穿透。正常数据编码后不会是空数组。 */
    private static final byte[] NULL_MARKER = new byte[0];
    private static final Duration NULL_TTL = Duration.ofMinutes(2);
    private static final Duration NULL_TTL_JITTER = Duration.ofSeconds(30);

    /** 重建和删除共用的锁：lock: + 缓存 key，每个 key 一把。 */
    private static final String LOCK_PREFIX = "lock:";
    /** 远大于一次重建（几毫秒）；持锁的进程挂掉后锁也会自己消失。 */
    private static final Duration LOCK_TTL = Duration.ofSeconds(10);
    /** 等锁最多 20 × 50 毫秒 = 1 秒。 */
    private static final int MAX_LOCK_RETRIES = 20;
    private static final Duration LOCK_RETRY_DELAY = Duration.ofMillis(50);
    /** 比较 token 再删除：只删自己的锁。比较和删除必须在一个脚本里，GET 之后再 DEL 中间会被插队。 */
    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT;

    static {
        RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>();
        RELEASE_LOCK_SCRIPT.setLocation(new ClassPathResource("unlock.lua"));
        RELEASE_LOCK_SCRIPT.setResultType(Long.class);
    }

    private final RedisTemplate<String, byte[]> redis;
    /**
     * perler.cache.enabled：第 9 天压测时关掉，用同一份代码对比加缓存前后。
     * isEnabled() 给不走 get 的缓存用（图纸计数的 Hash），开关只在这里定义一处。
     */
    @Getter
    private final boolean enabled;

    public CacheClient(RedisTemplate<String, byte[]> redis, @Value("${perler.cache.enabled:true}") boolean enabled) {
        this.redis = redis;
        this.enabled = enabled;
    }

    /**
     * 读缓存，没命中就拿锁重建。loader 返回 null 表示「不存在」，写入空值标记（TTL 2 分钟 + 0~30 秒）。
     * <ol>
     *     <li>开关关闭或当前在事务里：直接调用 loader，不读也不写。事务里能读到自己未提交的数据，
     *     写进缓存后事务回滚，缓存里就是从来没存在过的数据。</li>
     *     <li>读缓存：命中就返回；Redis 出错说明多半挂了，直接查库，不抢锁、不等待。</li>
     *     <li>没命中：抢锁。抢到就 double check、查库、写回，全程拿着锁（防击穿：同一时刻只有一个请求查库）。</li>
     *     <li>没抢到：等 50 毫秒后读缓存，别人建好了就返回；否则再抢，最多 20 次。</li>
     *     <li>等满或被中断：直接查库，<b>不写缓存</b>。只有拿着锁的人写缓存，删除也要拿同一把锁，
     *     所以删除和重建不会交错，不会把旧值写回刚删掉的缓存。</li>
     * </ol>
     * loader 的异常原样抛出：它是数据库或业务的错误，不能当成缓存出错吞掉、再查一次库。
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
        } catch (RuntimeException e) {
            log.warn("读缓存失败，直接查库，key={}", key, e);
            return loader.get();
        }
        if (hit != null) {
            return hit.value();
        }

        String lockKey = LOCK_PREFIX + key;
        for (int i = 0; i < MAX_LOCK_RETRIES; i++) {
            String token = UUID.randomUUID().toString();
            if (tryLock(lockKey, token)) {
                try {
                    return rebuild(key, ttl, jitter, codec, loader);   // 查库、写回都在锁里
                } finally {
                    unlock(lockKey, token);
                }
            }
            if (!sleepBeforeRetry()) {
                break;
            }
            hit = readQuietly(key, codec);   // 等的这段时间别人可能已经建好了
            if (hit != null) {
                return hit.value();
            }
        }
        log.warn("等锁超时或被中断，直接查库、不写缓存，key={}", key);
        return loader.get();
    }

    /**
     * 删除缓存：每个 key 拿锁删除（和重建互斥），失败只记日志（调用时数据库已经改完，不能让接口 500）。
     * <p>
     * 开关关闭时也删：关着缓存跑过写操作再打开，缓存里会是写之前的旧数据。
     */
    public void evict(String... keys) {
        for (String key : keys) {   // 逐个处理，重复的 key 删两次也没关系
            deleteKey(key);
        }
    }

    /** 拿着锁时调用：double check，没命中再查库并写回。loader 的异常原样抛出。 */
    private <T> T rebuild(String key, Duration ttl, Duration jitter, CacheCodec<T> codec, Supplier<T> loader) {
        Hit<T> hit = readQuietly(key, codec);   // 抢锁之前别人可能刚建好、刚释放
        if (hit != null) {
            return hit.value();
        }
        T value = loader.get();
        writeCache(key, ttl, jitter, codec, value);
        return value;
    }

    /** 拿锁删除；等锁超时或被中断也照样删：数据库已经改完了，不删的话旧缓存会留到 TTL 过期。 */
    private void deleteKey(String key) {
        String lockKey = LOCK_PREFIX + key;
        for (int i = 0; i < MAX_LOCK_RETRIES; i++) {
            String token = UUID.randomUUID().toString();
            if (tryLock(lockKey, token)) {
                try {
                    deleteQuietly(key);
                } finally {
                    unlock(lockKey, token);
                }
                return;
            }
            if (!sleepBeforeRetry()) {
                break;
            }
        }
        log.warn("等锁超时或被中断，不拿锁直接删除，key={}", key);
        deleteQuietly(key);
    }

    // ---------------------------------------------------------------- 不抛异常的 Redis 操作

    /**
     * 读一次缓存，不查库。返回 null 表示没命中（包括数据解码失败）；返回 Hit 表示命中，hit.value() 可能是 null。
     * Redis 的异常抛给调用方：只有第一次读需要区分「没命中」和「Redis 挂了」，其余地方用 {@link #readQuietly}。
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
            // 缓存的格式变了或数据坏了：当作没命中，重建时 SET 会覆盖
            log.warn("缓存数据解码失败，当作没命中，key={}", key, e);
            return null;
        }
    }

    /** 同 {@link #readCache}，Redis 出错时记 warn 并当作没命中。 */
    private <T> Hit<T> readQuietly(String key, CacheCodec<T> codec) {
        try {
            return readCache(key, codec);
        } catch (RuntimeException e) {
            log.warn("读缓存失败，当作没命中，key={}", key, e);
            return null;
        }
    }

    /** 写回缓存，value 为 null 时写空值标记。值和过期时间一条 SET 写入；编码或写入失败只记 warn。 */
    private <T> void writeCache(String key, Duration ttl, Duration jitter, CacheCodec<T> codec, T value) {
        try {
            if (value == null) {
                redis.opsForValue().set(key, NULL_MARKER, withJitter(NULL_TTL, NULL_TTL_JITTER));
            } else {
                redis.opsForValue().set(key, codec.encode(value), withJitter(ttl, jitter));
            }
        } catch (RuntimeException e) {
            log.warn("写缓存失败，key={}", key, e);
        }
    }

    private void deleteQuietly(String key) {
        try {
            redis.delete(key);
        } catch (RuntimeException e) {
            log.warn("删除缓存失败，key={}", key, e);
        }
    }

    /** SET lockKey token NX EX 10。Redis 出错时当作没抢到。 */
    private boolean tryLock(String lockKey, String token) {
        try {
            return Boolean.TRUE.equals(
                    redis.opsForValue().setIfAbsent(lockKey, token.getBytes(StandardCharsets.UTF_8), LOCK_TTL));
        } catch (RuntimeException e) {
            log.warn("获取锁失败，key={}", lockKey, e);
            return false;
        }
    }

    /**
     * 比较 token 后删除锁。参数要传字节：这个 template 的值序列化器是 byteArray()，传 String 会 ClassCastException，
     * 锁就只能等 10 秒后自己过期。释放失败只记 warn，锁同样会过期。
     */
    private void unlock(String lockKey, String token) {
        try {
            redis.execute(RELEASE_LOCK_SCRIPT, List.of(lockKey), (Object) token.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            log.warn("释放锁失败，key={}", lockKey, e);
        }
    }

    /** 等一会儿再重试。被中断时恢复中断标记并返回 false，调用方不再等待。 */
    private static boolean sleepBeforeRetry() {
        try {
            Thread.sleep(LOCK_RETRY_DELAY);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** ttl + 0~jitter（含两端）。nextLong 的上限不能是 0，所以 +1；精度到毫秒，Redis 的过期时间最多也只到毫秒。 */
    private static Duration withJitter(Duration ttl, Duration jitter) {
        return ttl.plusMillis(ThreadLocalRandom.current().nextLong(jitter.toMillis() + 1));
    }

    /** 命中时的结果。value 为 null 表示命中了空值标记（数据不存在）。 */
    private record Hit<T>(T value) {
    }
}
