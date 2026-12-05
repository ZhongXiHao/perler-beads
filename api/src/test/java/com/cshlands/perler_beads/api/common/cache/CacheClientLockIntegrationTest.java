package com.cshlands.perler_beads.api.common.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import tools.jackson.databind.json.JsonMapper;

/**
 * CacheClient 的互斥锁：并发重建只查一次库、全程持锁、锁会释放、等不到锁时不写缓存、double check、
 * 删除和重建互斥、删除等锁超时照样删。
 * <p>
 * 并发用例的 loader 故意慢于等锁间隔（300 毫秒 > 50 毫秒）：loader 很快的话，持锁的线程在别人醒来之前就写完了，
 * 锁放早了也看不出来（审查时出现过：锁在 double check 后就释放，loader 20 毫秒时只查 1 次，300 毫秒时查了 7 次）。
 * 「别人拿着锁」用 StringRedisTemplate 直接写锁 key 模拟。key 以 cache:it-lock: 开头，测试后连同锁 key 一起删除。
 */
@SpringBootTest
class CacheClientLockIntegrationTest {

    private static final String PREFIX = "cache:it-lock:";
    private static final Duration TTL = Duration.ofMinutes(30);
    private static final Duration JITTER = Duration.ofMinutes(5);

    record Item(String name) {
    }

    @Autowired
    private CacheClient client;
    @Autowired
    private StringRedisTemplate str;
    @Autowired
    private JsonMapper json;
    @MockitoSpyBean(name = "cacheRedisTemplate")
    private RedisTemplate<String, byte[]> cacheRedis;

    private final AtomicInteger loads = new AtomicInteger();

    @AfterEach
    void cleanUp() {
        for (String pattern : List.of(PREFIX + "*", "lock:" + PREFIX + "*")) {
            Set<String> keys = str.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                str.delete(keys);
            }
        }
    }

    // ---------------------------------------------------------------- 重建

    @Test
    void concurrentMissesQueryDatabaseOnceWhileHoldingTheLock() throws Exception {
        AtomicInteger loadsWithoutLock = new AtomicInteger();
        Supplier<Item> slowLoader = () -> {
            loads.incrementAndGet();
            if (!Boolean.TRUE.equals(str.hasKey(lockKey("hot")))) {
                loadsWithoutLock.incrementAndGet();   // 查库时锁必须还在
            }
            sleep(300);
            return new Item("x");
        };

        List<Item> results = runConcurrently(10, () -> get("hot", slowLoader));

        assertThat(loads).hasValue(1);
        assertThat(loadsWithoutLock).hasValue(0);
        assertThat(results).containsOnly(new Item("x"));
        assertThat(str.hasKey(lockKey("hot"))).isFalse();   // 用完释放，不等 10 秒过期
    }

    @Test
    void lockIsReleasedWhenLoaderFails() {
        Supplier<Item> failing = () -> {
            loads.incrementAndGet();
            throw new IllegalStateException("数据坏了");
        };

        assertThatThrownBy(() -> get("boom", failing)).isInstanceOf(IllegalStateException.class);
        assertThat(loads).hasValue(1);
        assertThat(str.hasKey(lockKey("boom"))).isFalse();
        assertThat(str.hasKey(PREFIX + "boom")).isFalse();
    }

    @Test
    void doubleCheckAfterAcquiringTheLock() {
        // 第一次读没命中之后、抢到锁之前，别人刚好建好了缓存并释放了锁：抢到锁后要再读一次，不能再查库。
        // get 里 opsForValue() 的调用顺序：① 读缓存 ② 抢锁 ③ double check，在 ② 之前写入缓存
        AtomicInteger calls = new AtomicInteger();
        doAnswer(invocation -> {
            if (calls.incrementAndGet() == 2) {
                str.opsForValue().set(PREFIX + "dc", "{\"name\":\"built-by-other\"}", TTL);
            }
            return invocation.callRealMethod();
        }).when(cacheRedis).opsForValue();

        assertThat(get("dc", loader(new Item("mine")))).isEqualTo(new Item("built-by-other"));
        assertThat(loads).hasValue(0);
    }

    @Test
    void waiterReturnsValueBuiltByTheLockHolder() throws Exception {
        holdLock("wait", Duration.ofSeconds(30));
        // 持锁的「别人」200 毫秒后建好缓存（锁不释放）：等待的请求醒来读缓存就能拿到，不用等锁
        CompletableFuture<Void> builder = CompletableFuture.runAsync(() -> {
            sleep(200);
            str.opsForValue().set(PREFIX + "wait", "{\"name\":\"built\"}", TTL);
        });

        long start = System.nanoTime();
        Item item = get("wait", loader(new Item("mine")));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        builder.get();

        assertThat(item).isEqualTo(new Item("built"));
        assertThat(loads).hasValue(0);
        assertThat(elapsedMillis).isLessThan(800);
    }

    @Test
    void givesUpAfterWaitingAndDoesNotWriteTheCache() {
        holdLock("held", Duration.ofSeconds(30));

        long start = System.nanoTime();
        Item item = get("held", loader(new Item("degraded")));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(item).isEqualTo(new Item("degraded"));
        assertThat(loads).hasValue(1);
        assertThat(elapsedMillis).isGreaterThanOrEqualTo(900);   // 等了 20 × 50 毫秒
        // 没拿锁就不写：删除和重建互斥依赖「只有持锁的人写缓存」
        assertThat(str.hasKey(PREFIX + "held")).isFalse();
        assertThat(str.opsForValue().get(lockKey("held"))).isEqualTo("someone-else");   // 别人的锁没动
    }

    @Test
    void redisFailureDoesNotWaitForTheLock() {
        doAnswer(invocation -> {
            throw new RedisConnectionFailureException("模拟 Redis 故障");
        }).when(cacheRedis).opsForValue();

        long start = System.nanoTime();
        assertThat(get("down", loader(new Item("d")))).isEqualTo(new Item("d"));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(loads).hasValue(1);
        assertThat(elapsedMillis).isLessThan(500);   // 第一次读就失败，直接查库，不去等 1 秒的锁
    }

    // ---------------------------------------------------------------- 删除

    @Test
    void evictionWaitsForAnInFlightRebuild() throws Exception {
        // 重建查库时读到的是旧值（还没提交的修改看不到），查库期间写操作提交并删除缓存。
        // 删除要等重建写完再删，删掉的正是旧值；不拿锁的话会先删、重建后写，旧值留到 TTL 过期
        CountDownLatch loading = new CountDownLatch(1);
        CompletableFuture<Item> rebuild = CompletableFuture.supplyAsync(() -> get("race", () -> {
            loading.countDown();
            sleep(300);
            return new Item("old");
        }));
        assertThat(loading.await(5, TimeUnit.SECONDS)).isTrue();

        client.evict(PREFIX + "race");
        rebuild.get(5, TimeUnit.SECONDS);

        assertThat(str.hasKey(PREFIX + "race")).isFalse();
        assertThat(str.hasKey(lockKey("race"))).isFalse();
    }

    @Test
    void evictionDeletesAnywayAfterTheWaitTimesOut() {
        str.opsForValue().set(PREFIX + "stuck", "{\"name\":\"old\"}");
        holdLock("stuck", Duration.ofSeconds(30));

        long start = System.nanoTime();
        client.evict(PREFIX + "stuck");
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        // 数据库已经改完了，等不到锁也要删，否则旧缓存会留到 TTL 过期
        assertThat(str.hasKey(PREFIX + "stuck")).isFalse();
        assertThat(elapsedMillis).isBetween(900L, 3_000L);
        assertThat(str.opsForValue().get(lockKey("stuck"))).isEqualTo("someone-else");
    }

    @Test
    void evictionWhileInterruptedDeletesWithoutWaiting() {
        str.opsForValue().set(PREFIX + "int", "{\"name\":\"old\"}");
        holdLock("int", Duration.ofSeconds(30));

        Thread.currentThread().interrupt();
        long start = System.nanoTime();
        client.evict(PREFIX + "int");
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        boolean stillInterrupted = Thread.interrupted();   // 读出并清除，不影响后面的测试

        assertThat(str.hasKey(PREFIX + "int")).isFalse();
        assertThat(stillInterrupted).isTrue();   // 中断标记要保留给调用方
        assertThat(elapsedMillis).isLessThan(500);
    }

    @Test
    void evictionReleasesItsLock() {
        str.opsForValue().set(PREFIX + "e", "{\"name\":\"a\"}");

        client.evict(PREFIX + "e", PREFIX + "e");

        assertThat(str.hasKey(PREFIX + "e")).isFalse();
        assertThat(str.hasKey(lockKey("e"))).isFalse();
    }

    // ---------------------------------------------------------------- 工具方法

    private Item get(String name, Supplier<Item> loader) {
        return client.get(PREFIX + name, TTL, JITTER, CacheCodec.json(json, Item.class), loader);
    }

    private Supplier<Item> loader(Item value) {
        return () -> {
            loads.incrementAndGet();
            return value;
        };
    }

    private static String lockKey(String name) {
        return "lock:" + PREFIX + name;
    }

    /** 模拟别人拿着锁。 */
    private void holdLock(String name, Duration ttl) {
        str.opsForValue().set(lockKey(name), "someone-else", ttl);
    }

    private static <T> List<T> runConcurrently(int threads, Supplier<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.get();
                }));
            }
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
