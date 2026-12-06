package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * 图纸计数缓存 cache:pattern:stat:{id}（Hash：favorites、refCount，TTL 30 秒 + 0~30 秒，不加锁、写操作不删）：
 * 过期前读到旧计数、过期后读到新的；收藏不删它；写操作的响应是实时计数；看不到的图纸不碰它；
 * HSET 和 EXPIRE 在一个 MULTI/EXEC 里；坏数据被覆盖；Redis 故障降级。
 * <p>
 * 只 spy StringRedisTemplate，和 PatternHotListIntegrationTest 共用一个 Spring 上下文。
 * 「过期」用删除 key 模拟；库里的计数直接用 SQL 改。作者用户 1、收藏者用户 2，标题前缀 it-stat-cache-。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternStatCacheIntegrationTest {

    private static final String TITLE_PREFIX = "it-stat-cache-";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper json;
    @MockitoSpyBean
    private StringRedisTemplate redis;

    private String authorToken;
    private String otherToken;
    private long patternId;

    @BeforeEach
    void createPublished() throws Exception {
        authorToken = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        otherToken = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));
        String body = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", TITLE_PREFIX + "a", "width", 1, "height", 1,
                                "brand", "MARD", "palette", List.of(1), "grid", "AQ=="))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        patternId = ((Number) JsonPath.read(body, "$.id")).longValue();
        publish().andExpect(status().isOk());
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
            redis.delete(List.of("cache:pattern:" + id, "cache:pattern:data:" + id, statKey(id)));
        }
        sessions.remove(authorToken);
        sessions.remove(otherToken);
    }

    @Test
    void countsAreCachedUntilTheKeyExpires() throws Exception {
        mvc.perform(anonymous()).andExpect(jsonPath("$.favorites").value(0)).andExpect(jsonPath("$.refCount").value(0));

        assertThat(redis.opsForHash().entries(statKey())).containsOnly(Map.entry("favorites", "0"), Map.entry("refCount", "0"));
        assertThat(redis.getExpire(statKey(), TimeUnit.MILLISECONDS))
                .isBetween(Duration.ofSeconds(25).toMillis(), Duration.ofSeconds(60).toMillis());   // 30 秒 + 0~30 秒

        setCounts(7, 3);
        mvc.perform(anonymous()).andExpect(jsonPath("$.favorites").value(0));   // 还没过期：旧计数

        redis.delete(statKey());                                                // 模拟过期
        mvc.perform(anonymous()).andExpect(jsonPath("$.favorites").value(7)).andExpect(jsonPath("$.refCount").value(3));
    }

    @Test
    void favoriteDoesNotEvictButItsResponseIsLive() throws Exception {
        mvc.perform(anonymous()).andExpect(jsonPath("$.favorites").value(0));

        mvc.perform(put("/patterns/{id}/favorite", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + otherToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.favorites").value(1));   // 收藏接口返回库里的新计数

        assertThat(redis.hasKey(statKey())).isTrue();                                  // 不删计数缓存
        mvc.perform(anonymous()).andExpect(jsonPath("$.favorites").value(0));        // 详情最多晚 1 分钟
    }

    @Test
    void writeResponsesUseLiveCounts() throws Exception {
        mvc.perform(anonymous()).andExpect(jsonPath("$.favorites").value(0));
        setCounts(5, 2);

        // 写操作的响应（loadDetail）直接查库，不读计数缓存
        publish().andExpect(status().isOk()).andExpect(jsonPath("$.favorites").value(5)).andExpect(jsonPath("$.refCount").value(2));
    }

    @Test
    void invisiblePatternDoesNotTouchStatCache() throws Exception {
        mvc.perform(post("/patterns/{id}/unpublish", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                .andExpect(status().isOk());

        mvc.perform(anonymous()).andExpect(status().isNotFound());

        assertThat(redis.hasKey(statKey())).isFalse();
    }

    @Test
    void deletedPatternIsNotFoundEvenWithCachedCounts() throws Exception {
        mvc.perform(anonymous()).andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/patterns/{id}", patternId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)).andExpect(status().isNoContent());

        // 计数缓存不随删除清掉，但元数据已是空值标记，读不到计数这一步
        mvc.perform(anonymous()).andExpect(status().isNotFound());
    }

    @Test
    void corruptHashIsReloadedAndOverwritten() throws Exception {
        redis.opsForHash().putAll(statKey(), Map.of("favorites", "abc", "refCount", "0"));
        setCounts(4, 0);

        mvc.perform(anonymous()).andExpect(status().isOk()).andExpect(jsonPath("$.favorites").value(4));

        assertThat(redis.opsForHash().get(statKey(), "favorites")).isEqualTo("4");
        assertThat(redis.getExpire(statKey(), TimeUnit.SECONDS)).isPositive();   // 原来没有 TTL，覆盖后有了
    }

    @Test
    void failedExpireDoesNotLeaveAKeyWithoutTtl() throws Exception {
        // HSET 和 EXPIRE 在一个 MULTI/EXEC 里：EXPIRE 这一步出错时 HSET 也不执行。分开写的话，
        // 会留下一个永不过期的计数，它再也不会刷新
        doThrow(new RedisConnectionFailureException("模拟 Redis 故障")).when(redis).expire(anyString(), any(Duration.class));

        mvc.perform(anonymous()).andExpect(status().isOk()).andExpect(jsonPath("$.favorites").value(0));

        assertThat(redis.hasKey(statKey())).isFalse();
        // 出错之后同一个连接池还能正常使用（没有残留的 MULTI 状态）
        mvc.perform(anonymous()).andExpect(status().isOk());
    }

    @Test
    void redisFailureFallsBackToDatabase() throws Exception {
        setCounts(6, 1);
        doThrow(new RedisConnectionFailureException("模拟 Redis 故障")).when(redis).opsForHash();

        mvc.perform(anonymous()).andExpect(status().isOk()).andExpect(jsonPath("$.favorites").value(6));
    }

    // ---------------------------------------------------------------- 工具方法

    private ResultActions publish() throws Exception {
        return mvc.perform(post("/patterns/{id}/publish", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken));
    }

    private void setCounts(int favorites, int refCount) {
        jdbc.update("UPDATE pattern SET favorites = ?, ref_count = ? WHERE id = ?", favorites, refCount, patternId);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder anonymous() {
        return get("/patterns/{id}", patternId);
    }

    private String statKey() {
        return statKey(patternId);
    }

    private static String statKey(long id) {
        return "cache:pattern:stat:" + id;
    }
}
