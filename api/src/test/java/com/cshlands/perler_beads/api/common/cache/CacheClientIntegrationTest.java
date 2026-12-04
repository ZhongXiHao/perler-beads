package com.cshlands.perler_beads.api.common.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

/**
 * CacheClient（读、空值、随机 TTL、事务里绕过、开关、出错降级、删除）。连本地 Redis，key 以 cache:it-client: 开头，
 * 测试后按前缀删除。原始字节用 StringRedisTemplate 的连接直接读，不经过 CacheClient 的序列化器。
 * cacheRedisTemplate 用 spy，只有模拟 Redis 故障的用例改它的行为。
 */
@SpringBootTest
class CacheClientIntegrationTest {

    private static final String PREFIX = "cache:it-client:";
    private static final Duration TTL = Duration.ofMinutes(30);
    private static final Duration JITTER = Duration.ofMinutes(5);

    record Item(String name, int n) {
    }

    @Autowired
    private CacheClient client;
    @Autowired
    private StringRedisTemplate str;
    @Autowired
    private JsonMapper json;
    @Autowired
    private TransactionTemplate tx;
    @MockitoSpyBean(name = "cacheRedisTemplate")
    private RedisTemplate<String, byte[]> cacheRedis;

    private CacheCodec<Item> codec;
    private final AtomicInteger loads = new AtomicInteger();

    @AfterEach
    void cleanUp() {
        Set<String> keys = str.keys(PREFIX + "*");
        if (keys != null && !keys.isEmpty()) {
            str.delete(keys);
        }
    }

    // ---------------------------------------------------------------- 命中、空值、TTL

    @Test
    void secondGetHitsCacheAndStoresPlainJson() {
        Item first = get("hit", loader(new Item("a", 1)));
        Item second = get("hit", loader(new Item("changed", 2)));

        assertThat(loads).hasValue(1);
        assertThat(second).isEqualTo(first).isEqualTo(new Item("a", 1));
        // 原样存 JSON 字节，不是 JDK 序列化（aced0005 开头）
        assertThat(new String(raw("hit"), StandardCharsets.UTF_8)).isEqualTo("{\"name\":\"a\",\"n\":1}");
        assertThat(ttlMillis("hit")).isBetween(TTL.toMillis() - 5_000, TTL.plus(JITTER).toMillis());
    }

    @Test
    void missingValueIsCachedAsEmptyMarkerWithShortTtl() {
        assertThat(get("null", loader(null))).isNull();
        assertThat(get("null", loader(new Item("late", 1)))).isNull();   // 空值命中，不再调用 loader

        assertThat(loads).hasValue(1);
        assertThat(raw("null")).isEmpty();                           // Redis 里是空字符串
        assertThat(ttlMillis("null")).isBetween(115_000L, 150_000L); // 2 分钟 + 0~30 秒
    }

    @Test
    void zeroJitterStillCaches() {
        // nextLong(0) 会抛异常；之前被写缓存的 catch 吞掉，这个 key 永远写不进去
        client.get(PREFIX + "zero", TTL, Duration.ZERO, codec(), loader(new Item("z", 0)));
        client.get(PREFIX + "zero", TTL, Duration.ZERO, codec(), loader(new Item("z", 0)));

        assertThat(loads).hasValue(1);
        assertThat(ttlMillis("zero")).isBetween(TTL.toMillis() - 5_000, TTL.toMillis());
    }

    @Test
    void corruptValueIsReloadedAndOverwritten() {
        str.opsForValue().set(PREFIX + "bad", "not json", TTL);

        assertThat(get("bad", loader(new Item("b", 2)))).isEqualTo(new Item("b", 2));
        assertThat(get("bad", loader(new Item("b", 2)))).isEqualTo(new Item("b", 2));

        assertThat(loads).hasValue(1);   // 第一次就覆盖了坏数据，第二次命中
        assertThat(new String(raw("bad"), StandardCharsets.UTF_8)).isEqualTo("{\"name\":\"b\",\"n\":2}");
    }

    // ---------------------------------------------------------------- 绕过缓存

    @Test
    void bypassesCacheInsideTransaction() {
        tx.executeWithoutResult(status -> {
            get("tx", loader(new Item("t", 3)));
            get("tx", loader(new Item("t", 3)));
        });

        assertThat(loads).hasValue(2);
        assertThat(str.hasKey(PREFIX + "tx")).isFalse();
    }

    @Test
    void disabledClientBypassesCacheButStillEvicts() {
        CacheClient off = new CacheClient(cacheRedis, false);
        off.get(PREFIX + "off", TTL, JITTER, codec(), loader(new Item("o", 4)));
        off.get(PREFIX + "off", TTL, JITTER, codec(), loader(new Item("o", 4)));

        assertThat(loads).hasValue(2);
        assertThat(str.hasKey(PREFIX + "off")).isFalse();

        // 关着缓存跑写操作也要删，否则再打开时缓存里是写之前的旧数据
        str.opsForValue().set(PREFIX + "stale", "x");
        off.evict(PREFIX + "stale");
        assertThat(str.hasKey(PREFIX + "stale")).isFalse();
    }

    // ---------------------------------------------------------------- 出错

    @Test
    void loaderExceptionPropagatesAndNothingIsCached() {
        Supplier<Item> failing = () -> {
            loads.incrementAndGet();
            throw new IllegalStateException("数据坏了");
        };

        assertThatThrownBy(() -> get("boom", failing)).isInstanceOf(IllegalStateException.class).hasMessage("数据坏了");
        assertThat(loads).hasValue(1);   // 不能当成缓存出错再调用一次
        assertThat(str.hasKey(PREFIX + "boom")).isFalse();
    }

    @Test
    void redisReadFailureFallsBackToLoaderOnce() {
        doThrow(new RedisConnectionFailureException("模拟 Redis 故障")).when(cacheRedis).opsForValue();

        assertThat(get("down", loader(new Item("d", 5)))).isEqualTo(new Item("d", 5));
        assertThat(loads).hasValue(1);
    }

    @Test
    void redisWriteFailureStillReturnsLoadedValue() {
        // 第一次 opsForValue()（读）正常，第二次（写回）失败
        doCallRealMethod().doThrow(new RedisConnectionFailureException("模拟 Redis 故障"))
                .when(cacheRedis).opsForValue();

        assertThat(get("wfail", loader(new Item("w", 6)))).isEqualTo(new Item("w", 6));
        assertThat(loads).hasValue(1);
        assertThat(str.hasKey(PREFIX + "wfail")).isFalse();
    }

    // ---------------------------------------------------------------- 删除

    @Test
    void evictDeletesAllKeysAndToleratesDuplicates() {
        str.opsForValue().set(PREFIX + "e1", "x");
        str.opsForValue().set(PREFIX + "e2", "x");

        // Set.of 遇到重复元素会抛 IllegalArgumentException；发布、删除没有事务，直接调用时会让接口 500
        client.evict(PREFIX + "e1", PREFIX + "e2", PREFIX + "e1");

        assertThat(str.hasKey(PREFIX + "e1")).isFalse();
        assertThat(str.hasKey(PREFIX + "e2")).isFalse();
    }

    @Test
    void evictFailureIsSwallowed() {
        doThrow(new RedisConnectionFailureException("模拟 Redis 故障")).when(cacheRedis).delete(ArgumentMatchers.<Collection<String>>any());

        client.evict(PREFIX + "x");   // 不抛异常
    }

    // ---------------------------------------------------------------- 工具方法

    private Item get(String name, Supplier<Item> loader) {
        return client.get(PREFIX + name, TTL, JITTER, codec(), loader);
    }

    private CacheCodec<Item> codec() {
        if (codec == null) {
            codec = CacheCodec.json(json, Item.class);
        }
        return codec;
    }

    /** 每次调用计数，返回 value（可以是 null）。 */
    private Supplier<Item> loader(Item value) {
        return () -> {
            loads.incrementAndGet();
            return value;
        };
    }

    private byte[] raw(String name) {
        byte[] key = (PREFIX + name).getBytes(StandardCharsets.UTF_8);
        return str.execute((RedisCallback<byte[]>) connection -> connection.stringCommands().get(key));
    }

    private long ttlMillis(String name) {
        return str.getExpire(PREFIX + name, TimeUnit.MILLISECONDS);
    }
}
