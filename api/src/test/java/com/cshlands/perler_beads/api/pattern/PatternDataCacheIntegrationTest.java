package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
 * 图纸内容缓存 cache:pattern:data:{id}（palette + grid，二进制）：命中、看不到的图纸不读内容、写操作一起删除、
 * 写操作的响应不读缓存、并发重建只查一次、坏数据被覆盖、缺 pattern_data 时 500 且不缓存。
 * <p>
 * spy 的组合和 PatternMetaCacheIntegrationTest 相同，共用一个 Spring 上下文（每多一种组合就多一个上下文、多占数据库连接）。
 * 默认图纸 1×1、palette [A1(1)]、grid [1]。标题前缀 it-data-cache-，测试后连同缓存、榜单一起删除。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternDataCacheIntegrationTest {

    private static final String TITLE_PREFIX = "it-data-cache-";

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
    private long patternId;

    @BeforeEach
    void createDraft() throws Exception {
        authorToken = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        String body = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(content(List.of(1), "AQ=="))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        patternId = ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    @AfterEach
    void cleanUp() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", Long.class, TITLE_PREFIX + "%");
        for (Long id : ids) {
            jdbc.update("DELETE FROM pattern_color WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern WHERE id = ?", id);
            redis.opsForZSet().remove(PatternHotRank.HOT_RANK_KEY, String.valueOf(id));
            redis.delete(List.of("cache:pattern:" + id, dataKey(id), "cache:pattern:stat:" + id));
        }
        sessions.remove(authorToken);
    }

    // ---------------------------------------------------------------- 读

    @Test
    void secondReadHitsDataCacheEvenForASingleCell() throws Exception {
        // 1×1 的 grid 只有 1 个字节：解码的长度检查写错时，这里每次都解码失败、退回查库
        mvc.perform(asAuthor()).andExpect(status().isOk());
        clearInvocations(patternMapper);

        mvc.perform(asAuthor()).andExpect(status().isOk())
                .andExpect(jsonPath("$.grid").value("AQ=="))
                .andExpect(jsonPath("$.palette[0].code").value("A1"));

        verify(patternMapper, never()).selectPatternDataById(any());
        byte[] raw = cacheRedis.opsForValue().get(dataKey());
        assertThat(raw).isNotNull().startsWith(1, 1, 1);   // 版本 1、gridFormat 1、palette 1 色
    }

    @Test
    void invisiblePatternDoesNotReadContent() throws Exception {
        clearInvocations(patternMapper);

        mvc.perform(get("/patterns/{id}", patternId)).andExpect(status().isNotFound());   // 匿名看草稿

        verify(patternMapper, never()).selectPatternDataById(any());
        assertThat(redis.hasKey(dataKey())).isFalse();
    }

    @Test
    void concurrentMissesQueryPatternDataOnce() throws Exception {
        publish().andExpect(status().isOk());
        mvc.perform(anonymous()).andExpect(status().isOk());   // 元数据进缓存，只看内容的重建
        redis.delete(dataKey());
        PatternMapper real = sqlSession.getMapper(PatternMapper.class);
        doAnswer(invocation -> {
            Thread.sleep(300);   // 慢于等锁间隔 50 毫秒
            return real.selectPatternDataById(invocation.getArgument(0));
        }).when(patternMapper).selectPatternDataById(any());
        clearInvocations(patternMapper);

        List<Integer> statuses = runConcurrently(10, () -> mvc.perform(anonymous()).andReturn().getResponse().getStatus());

        assertThat(statuses).containsOnly(200);
        verify(patternMapper, times(1)).selectPatternDataById(patternId);
    }

    @Test
    void corruptDataIsReloadedAndOverwritten() throws Exception {
        cacheRedis.opsForValue().set(dataKey(), new byte[]{9, 9, 9});   // 版本 9：格式改过之后的旧缓存

        mvc.perform(asAuthor()).andExpect(status().isOk()).andExpect(jsonPath("$.grid").value("AQ=="));

        assertThat(cacheRedis.opsForValue().get(dataKey())).startsWith(1);
    }

    @Test
    void missingPatternDataIsServerErrorAndNotCached() throws Exception {
        jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", patternId);

        mvc.perform(asAuthor()).andExpect(status().isInternalServerError());

        // loader 抛异常、不返回 null：返回 null 的话会被缓存成空值标记
        assertThat(redis.hasKey(dataKey())).isFalse();
    }

    // ---------------------------------------------------------------- 写

    @Test
    void updateReplacesCachedContent() throws Exception {
        mvc.perform(asAuthor()).andExpect(jsonPath("$.palette[0].id").value(1));   // 内容进缓存

        Map<String, Object> body = new HashMap<>(content(List.of(190), "AQ=="));
        body.put("version", 0);
        mvc.perform(put("/patterns/{id}", patternId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(body)))
                .andExpect(status().isOk());

        mvc.perform(asAuthor()).andExpect(jsonPath("$.palette[0].id").value(190));
    }

    @Test
    void statusChangesAlsoEvictContent() throws Exception {
        mvc.perform(asAuthor()).andExpect(status().isOk());
        assertThat(redis.hasKey(dataKey())).isTrue();

        publish().andExpect(status().isOk());

        assertThat(redis.hasKey(dataKey())).isFalse();
    }

    @Test
    void writeResponseComesFromDatabaseEvenIfEvictionFailed() throws Exception {
        // 缓存里是一份旧内容，而且这次删除失败了：发布的响应仍要是库里的内容，写操作的响应不读缓存
        PatternDataCodec codec = PatternDataCodec.INSTANCE;
        cacheRedis.opsForValue().set(dataKey(), codec.encode(new PatternData(1, List.of(190), new byte[]{1})));
        doThrow(new RedisConnectionFailureException("模拟 Redis 故障")).when(cacheRedis).delete(anyString());

        publish().andExpect(status().isOk()).andExpect(jsonPath("$.palette[0].id").value(1));
    }

    // ---------------------------------------------------------------- 工具方法

    private static Map<String, Object> content(List<Integer> palette, String grid) {
        return Map.of("title", TITLE_PREFIX + "a", "width", 1, "height", 1, "brand", "MARD",
                "palette", palette, "grid", grid);
    }

    private ResultActions publish() throws Exception {
        return mvc.perform(post("/patterns/{id}/publish", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken));
    }

    private String dataKey() {
        return dataKey(patternId);
    }

    private static String dataKey(long id) {
        return "cache:pattern:data:" + id;
    }

    private MockHttpServletRequestBuilder asAuthor() {
        return get("/patterns/{id}", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken);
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
