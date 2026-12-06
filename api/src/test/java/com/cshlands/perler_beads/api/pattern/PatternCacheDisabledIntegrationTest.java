package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * perler.cache.enabled=false（第 9 天压测对比用）：图纸详情的元数据、内容、计数三种缓存都不读不写，结果照常且是实时的。
 * 计数缓存不走 CacheClient.get，开关要单独判断，最容易漏。标题前缀 it-cache-off-。
 */
@SpringBootTest(properties = "perler.cache.enabled=false")
@AutoConfigureMockMvc
class PatternCacheDisabledIntegrationTest {

    private static final String TITLE_PREFIX = "it-cache-off-";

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

    private String token;

    @AfterEach
    void cleanUp() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", Long.class, TITLE_PREFIX + "%");
        for (Long id : ids) {
            jdbc.update("DELETE FROM pattern_color WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern WHERE id = ?", id);
            redis.delete(List.of("cache:pattern:" + id, "cache:pattern:data:" + id, "cache:pattern:stat:" + id));
        }
        sessions.remove(token);
    }

    @Test
    void detailNeitherReadsNorWritesAnyCache() throws Exception {
        token = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        String body = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("title", TITLE_PREFIX + "a", "width", 1, "height", 1,
                                "brand", "MARD", "palette", List.of(1), "grid", "AQ=="))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(body, "$.id")).longValue();

        mvc.perform(get("/patterns/{id}", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andExpect(status().isOk());
        jdbc.update("UPDATE pattern SET favorites = 9 WHERE id = ?", id);
        mvc.perform(get("/patterns/{id}", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(jsonPath("$.favorites").value(9));   // 每次查库，马上看到

        assertThat(redis.hasKey("cache:pattern:" + id)).isFalse();
        assertThat(redis.hasKey("cache:pattern:data:" + id)).isFalse();
        assertThat(redis.hasKey("cache:pattern:stat:" + id)).isFalse();
    }
}
