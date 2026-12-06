package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * 图纸元数据缓存 cache:pattern:{id}：命中、可见性在读缓存之后判断、计数不进缓存、各写操作删除缓存的时机、
 * 并发重建只查一次库、删除和重建互斥、Redis 故障降级。
 * <p>
 * 作者是种子用户 1，其他用户是种子用户 2。标题以 it-meta-cache- 开头，测试后连同缓存、榜单、收藏一起删除。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternMetaCacheIntegrationTest {

    private static final String TITLE_PREFIX = "it-meta-cache-";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper json;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private SqlSessionTemplate sqlSession;
    @MockitoSpyBean
    private PatternMapper patternMapper;
    @MockitoSpyBean(name = "cacheRedisTemplate")
    private RedisTemplate<String, byte[]> cacheRedis;

    private String authorToken;
    private String otherToken;
    private long patternId;

    @BeforeEach
    void createDraft() throws Exception {
        authorToken = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        otherToken = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));
        patternId = create("a");
    }

    @AfterEach
    void cleanUp() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", Long.class, TITLE_PREFIX + "%");
        for (Long id : ids) {
            jdbc.update("DELETE FROM favorite WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_color WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern WHERE id = ?", id);
            redis.opsForZSet().remove(PatternHotRank.HOT_RANK_KEY, String.valueOf(id));
            redis.delete(List.of(key(id), key(id + 1), dataKey(id), "cache:pattern:stat:" + id));   // id + 1：createClearsNullMarkerLeftByEarlierRead 预先写的
        }
        sessions.remove(authorToken);
        sessions.remove(otherToken);
    }

    // ---------------------------------------------------------------- 读

    @Test
    void secondReadHitsCacheAndVisibilityIsCheckedAfterReading() throws Exception {
        mvc.perform(asAuthor()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"));
        assertThat(redis.hasKey(key())).isTrue();
        clearInvocations(patternMapper);

        // 缓存里存的是草稿元数据，谁能看到每次现判断，不是「作者读过就缓存成可见」
        mvc.perform(asAuthor()).andExpect(status().isOk());
        mvc.perform(asOther()).andExpect(status().isNotFound());
        mvc.perform(anonymous()).andExpect(status().isNotFound());
        mvc.perform(get("/patterns/{id}/colors", patternId)).andExpect(status().isNotFound());   // 用色统计共用这份缓存

        verify(patternMapper, times(0)).selectPatternMetaById(any());
    }

    @Test
    void countsAreNotCachedWithMeta() throws Exception {
        publish().andExpect(status().isOk());
        mvc.perform(anonymous()).andExpect(jsonPath("$.favorites").value(0));   // 元数据、计数进了缓存

        mvc.perform(put("/patterns/{id}/favorite", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + otherToken))
                .andExpect(status().isOk());

        // 收藏不删元数据缓存，元数据里也没有计数；计数在自己的短缓存里，删掉之后读到的是新的
        assertThat(redis.hasKey(key())).isTrue();
        assertThat(redis.opsForValue().get(key())).doesNotContain("favorites");
        redis.delete("cache:pattern:stat:" + patternId);
        mvc.perform(anonymous()).andExpect(jsonPath("$.favorites").value(1));
    }

    @Test
    void nonPositiveIdIsNotFoundWithoutCaching() throws Exception {
        mvc.perform(get("/patterns/{id}", 0)).andExpect(status().isNotFound());
        mvc.perform(get("/patterns/{id}", -1)).andExpect(status().isNotFound());

        assertThat(redis.hasKey(key(0))).isFalse();
        assertThat(redis.hasKey(key(-1))).isFalse();
    }

    @Test
    void concurrentMissesQueryDatabaseOnce() throws Exception {
        publish().andExpect(status().isOk());
        redis.delete(key());
        PatternMapper real = sqlSession.getMapper(PatternMapper.class);
        doAnswer(invocation -> {
            Thread.sleep(300);   // 慢于等锁间隔 50 毫秒，锁放早了才看得出来
            return real.selectPatternMetaById(invocation.getArgument(0));
        }).when(patternMapper).selectPatternMetaById(any());
        clearInvocations(patternMapper);   // 新建、发布返回详情时各查过一次

        List<Integer> statuses = runConcurrently(10, () -> mvc.perform(anonymous()).andReturn().getResponse().getStatus());

        assertThat(statuses).containsOnly(200);
        verify(patternMapper, times(1)).selectPatternMetaById(patternId);
    }

    @Test
    void redisFailureFallsBackToDatabase() throws Exception {
        publish().andExpect(status().isOk());
        doThrow(new RedisConnectionFailureException("模拟 Redis 故障")).when(cacheRedis).opsForValue();

        mvc.perform(anonymous()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    // ---------------------------------------------------------------- 写操作删除缓存

    @Test
    void publishAndUnpublishTakeEffectImmediately() throws Exception {
        mvc.perform(asAuthor()).andExpect(jsonPath("$.status").value("DRAFT"));   // 缓存草稿

        publish().andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        mvc.perform(anonymous()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));

        // 撤回后匿名用户马上看不到，不能再从缓存里拿到已发布的元数据
        mvc.perform(post("/patterns/{id}/unpublish", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"));
        mvc.perform(anonymous()).andExpect(status().isNotFound());
    }

    @Test
    void readJustBeforeTheStatusUpdateDoesNotLeaveStaleCache() throws Exception {
        // 发布的 UPDATE 执行前，正好有一次读把草稿写进缓存。删除必须在 UPDATE 之后，才能删掉这份旧值；
        // 先删缓存再 UPDATE 的话，草稿会留在缓存里，已发布的图纸 30 分钟内对别人都是 404
        PatternMapper real = sqlSession.getMapper(PatternMapper.class);
        doAnswer(invocation -> {
            // 另开线程读：同一线程里嵌套请求会改掉外层请求的 UserHolder
            CompletableFuture.runAsync(() -> {
                try {
                    mvc.perform(asAuthor()).andExpect(jsonPath("$.status").value("DRAFT"));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).get(5, TimeUnit.SECONDS);
            assertThat(redis.hasKey(key())).isTrue();
            return real.updateStatus(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2),
                    invocation.getArgument(3), invocation.getArgument(4));
        }).when(patternMapper).updateStatus(any(Long.class), any(Long.class), any(), any(), anyBoolean());

        publish().andExpect(status().isOk());

        mvc.perform(anonymous()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    @Test
    void idempotentPublishAlsoEvicts() throws Exception {
        publish().andExpect(status().isOk());
        redis.opsForValue().set(key(), "stale");   // 之前的删除失败留下的旧缓存

        publish().andExpect(status().isOk());

        assertThat(redis.hasKey(key())).isFalse();
    }

    @Test
    void failedTransitionDoesNotEvict() throws Exception {
        mvc.perform(asAuthor()).andExpect(status().isOk());
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", PatternStatus.OFF_SHELF.code(), patternId);
        redis.opsForValue().set(key(), "marker");

        publish().andExpect(status().isConflict());   // 已下架不能发布，库没变，缓存也不用删

        assertThat(redis.opsForValue().get(key())).isEqualTo("marker");
    }

    @Test
    void updateEvictsAfterCommit() throws Exception {
        mvc.perform(asAuthor()).andExpect(jsonPath("$.title").value(TITLE_PREFIX + "a"));

        update(0).andExpect(status().isOk());

        mvc.perform(asAuthor()).andExpect(jsonPath("$.title").value(TITLE_PREFIX + "b"));
    }

    @Test
    void rolledBackUpdateDoesNotEvict() throws Exception {
        mvc.perform(asAuthor()).andExpect(status().isOk());
        assertThat(redis.hasKey(key())).isTrue();

        update(99).andExpect(status().isConflict());   // 版本冲突，事务回滚

        assertThat(redis.hasKey(key())).isTrue();
    }

    @Test
    void deleteEvictsAndCachesNullMarker() throws Exception {
        publish().andExpect(status().isOk());
        mvc.perform(anonymous()).andExpect(status().isOk());

        mvc.perform(delete("/patterns/{id}", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                .andExpect(status().isNoContent());

        mvc.perform(anonymous()).andExpect(status().isNotFound());
        mvc.perform(asAuthor()).andExpect(status().isNotFound());
        assertThat(redis.opsForValue().get(key())).isEmpty();   // 已删除和不存在一样缓存空值标记
        long ttl = redis.getExpire(key(), TimeUnit.SECONDS);
        assertThat(ttl).isBetween(100L, 150L);                  // 空值的短 TTL：2 分钟 + 0~30 秒
    }

    @Test
    void createClearsNullMarkerLeftByEarlierRead() throws Exception {
        // id 自增可以猜到：新建之前有人读过下一个 id，缓存里是空值标记
        redis.opsForValue().set(key(patternId + 1), "");

        long next = create("next");

        assertThat(next).isEqualTo(patternId + 1);   // 测试进程不并行，下一个 id 就是它
        mvc.perform(get("/patterns/{id}", next).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                .andExpect(status().isOk());
    }

    @Test
    void unpublishWaitsForAnInFlightRebuild() throws Exception {
        // 匿名请求重建缓存时读到的是已发布；查库期间作者撤回。撤回的删除要等重建写完再删，
        // 否则先删、后写，已发布的元数据会在缓存里留 30 分钟，草稿被所有人看到
        publish().andExpect(status().isOk());
        redis.delete(key());
        PatternMapper real = sqlSession.getMapper(PatternMapper.class);
        CountDownLatch loading = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(invocation -> {
            PatternMetaRow row = real.selectPatternMetaById(invocation.getArgument(0));
            if (first.getAndSet(false)) {   // 只拖慢匿名请求的重建，撤回接口自己的 loadDetail 不拖
                loading.countDown();
                Thread.sleep(300);
            }
            return row;
        }).when(patternMapper).selectPatternMetaById(any());

        CompletableFuture<Integer> rebuild = CompletableFuture.supplyAsync(() -> {
            try {
                return mvc.perform(anonymous()).andReturn().getResponse().getStatus();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(loading.await(5, TimeUnit.SECONDS)).isTrue();
        mvc.perform(post("/patterns/{id}/unpublish", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                .andExpect(status().isOk());

        assertThat(rebuild.get(5, TimeUnit.SECONDS)).isEqualTo(200);   // 撤回之前开始的读，看到已发布没问题
        mvc.perform(anonymous()).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- 工具方法

    private long create(String suffix) throws Exception {
        String body = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(content(suffix))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private static Map<String, Object> content(String suffix) {
        return Map.of("title", TITLE_PREFIX + suffix, "width", 1, "height", 1, "brand", "MARD",
                "palette", List.of(1), "grid", "AQ==");
    }

    private ResultActions publish() throws Exception {
        return mvc.perform(post("/patterns/{id}/publish", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken));
    }

    private ResultActions update(int version) throws Exception {
        Map<String, Object> body = new HashMap<>(content("b"));
        body.put("version", version);
        return mvc.perform(put("/patterns/{id}", patternId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    private String key() {
        return key(patternId);
    }

    private static String key(long id) {
        return "cache:pattern:" + id;
    }

    private static String dataKey(long id) {
        return "cache:pattern:data:" + id;
    }

    private MockHttpServletRequestBuilder asAuthor() {
        return get("/patterns/{id}", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken);
    }

    private MockHttpServletRequestBuilder asOther() {
        return get("/patterns/{id}", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + otherToken);
    }

    private MockHttpServletRequestBuilder anonymous() {
        return get("/patterns/{id}", patternId);
    }

    private interface Task<T> {
        T run() throws Exception;
    }

    private static <T> List<T> runConcurrently(int threads, Task<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.run();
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
}
