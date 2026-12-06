package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * DELETE /patterns/{id}：软删除、任何状态都能删、重复删除 404、写权限。
 * 作者是种子用户 1，其他用户是种子用户 2。每个用例先建一张草稿。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternDeleteIntegrationTest {

    private static final String TITLE_PREFIX = "it-delete-";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JsonMapper json;
    @Autowired
    private PatternMapper patternMapper;

    private String authorToken;
    private String otherToken;
    private long patternId;

    @BeforeEach
    void createDraft() throws Exception {
        authorToken = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        otherToken = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));

        String response = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", TITLE_PREFIX + "draft",
                                "width", 1,
                                "height", 1,
                                "brand", "MARD",
                                "palette", List.of(1),
                                "grid", "AQ=="))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        patternId = ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    @AfterEach
    void cleanUp() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", Long.class, TITLE_PREFIX + "%");
        for (Long id : ids) {
            jdbc.update("DELETE FROM pattern_color WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern WHERE id = ?", id);
            redis.delete(List.of("cache:pattern:" + id, "cache:pattern:data:" + id, "cache:pattern:stat:" + id));   // GET 写入的缓存
            // 通过接口发布会写入热门榜
            redis.opsForZSet().remove(PatternHotRank.HOT_RANK_KEY, String.valueOf(id));
        }
        sessions.remove(authorToken);
        sessions.remove(otherToken);
    }

    @Test
    void authorDeletesDraftAsSoftDelete() throws Exception {
        deleteAs(authorToken)
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(dbDeleted()).isEqualTo(1);
        // 软删除：pattern_data、pattern_color 都保留
        assertThat(count("pattern_data")).isEqualTo(1);
        assertThat(count("pattern_color")).isEqualTo(1);
        // 作者自己也看不到了
        mvc.perform(get("/patterns/{id}", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void publishedAndOffShelfCanBeDeletedByAuthor() throws Exception {
        setStatus(PatternStatus.PUBLISHED);
        deleteAs(authorToken).andExpect(status().isNoContent());
        mvc.perform(get("/patterns/{id}", patternId)).andExpect(status().isNotFound());

        jdbc.update("UPDATE pattern SET deleted = 0, status = ? WHERE id = ?", PatternStatus.OFF_SHELF.code(), patternId);
        deleteAs(authorToken).andExpect(status().isNoContent());
        assertThat(dbDeleted()).isEqualTo(1);
    }

    @Test
    void deletingTwiceReturns404() throws Exception {
        deleteAs(authorToken).andExpect(status().isNoContent());
        deleteAs(authorToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));
    }

    @Test
    void deletedPatternRejectsOtherWrites() throws Exception {
        deleteAs(authorToken).andExpect(status().isNoContent());

        mvc.perform(post("/patterns/{id}/publish", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void otherUserGets404OnDraftAnd403OnPublished() throws Exception {
        deleteAs(otherToken)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));

        setStatus(PatternStatus.PUBLISHED);
        deleteAs(otherToken)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PATTERN_FORBIDDEN"));

        assertThat(dbDeleted()).isZero();
    }

    @Test
    void requiresLogin() throws Exception {
        mvc.perform(delete("/patterns/{id}", patternId)).andExpect(status().isUnauthorized());
        assertThat(dbDeleted()).isZero();
    }

    @Test
    void softDeleteSqlIsNoOpOnAlreadyDeleted() {
        // 模拟并发：两个删除请求都通过了检查，后一个 UPDATE 应影响 0 行
        assertThat(patternMapper.softDelete(patternId, 1L)).isEqualTo(1);
        assertThat(patternMapper.softDelete(patternId, 1L)).isZero();
        // user_id 条件：不是作者的 UPDATE 也影响 0 行
        jdbc.update("UPDATE pattern SET deleted = 0 WHERE id = ?", patternId);
        assertThat(patternMapper.softDelete(patternId, 2L)).isZero();
    }

    private ResultActions deleteAs(String token) throws Exception {
        return mvc.perform(delete("/patterns/{id}", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private void setStatus(PatternStatus status) {
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", status.code(), patternId);
    }

    private int dbDeleted() {
        return jdbc.queryForObject("SELECT deleted FROM pattern WHERE id = ?", Integer.class, patternId);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE pattern_id = ?", Integer.class, patternId);
    }
}
