package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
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
 * POST /patterns/{id}/publish 和 /unpublish：状态流转、幂等、平台下架不可操作、写权限。
 * 作者是种子用户 1，其他用户是种子用户 2。每个用例先建一张草稿。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternStatusIntegrationTest {

    private static final String TITLE_PREFIX = "it-status-";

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
    void publishMakesDraftVisibleToOthersAndKeepsVersion() throws Exception {
        action(authorToken, "publish")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.version").value(0));   // 状态变化不改版本号

        mvc.perform(get("/patterns/{id}", patternId)).andExpect(status().isOk());
    }

    @Test
    void publishIsIdempotent() throws Exception {
        action(authorToken, "publish").andExpect(status().isOk());
        action(authorToken, "publish")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    @Test
    void unpublishHidesPatternFromOthers() throws Exception {
        action(authorToken, "publish").andExpect(status().isOk());

        action(authorToken, "unpublish")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"));

        mvc.perform(get("/patterns/{id}", patternId)).andExpect(status().isNotFound());
        mvc.perform(get("/patterns/{id}", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                .andExpect(status().isOk());
    }

    @Test
    void publishRecordsFirstPublishTimeOnly() throws Exception {
        assertThat(publishTime()).isNull();   // 草稿还没发布过

        action(authorToken, "publish").andExpect(status().isOk());
        assertThat(publishTime()).isNotNull();

        // 把首次发布时间挪到过去，撤回再发布后应该原样保留：作者不能靠撤回再发布把图纸顶上热门榜
        jdbc.update("UPDATE pattern SET publish_time = '2026-01-01 00:00:00' WHERE id = ?", patternId);
        action(authorToken, "unpublish").andExpect(status().isOk());
        action(authorToken, "publish").andExpect(status().isOk());

        assertThat(publishTime()).isEqualTo("2026-01-01 00:00:00");
    }

    @Test
    void detailCarriesPublishTime() throws Exception {
        // 草稿从没发布过：null（字段在，值为 null）
        mvc.perform(get("/patterns/{id}", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishTime").value(nullValue()));

        action(authorToken, "publish")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishTime").value(publishTime().replace(' ', 'T') + "Z"));
        String firstPublish = publishTime();

        // 撤回后保留，详情照样返回
        action(authorToken, "unpublish")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publishTime").value(firstPublish.replace(' ', 'T') + "Z"));
    }

    @Test
    void publishTimeIsUtc() throws Exception {
        action(authorToken, "publish").andExpect(status().isOk());

        // 和 create_time 一样存 UTC：两者相差不应超过几秒（时区错了会差整小时）
        Long diff = jdbc.queryForObject(
                "SELECT ABS(TIMESTAMPDIFF(SECOND, create_time, publish_time)) FROM pattern WHERE id = ?",
                Long.class, patternId);
        assertThat(diff).isLessThan(60);
    }

    @Test
    void unpublishDraftIsIdempotent() throws Exception {
        action(authorToken, "unpublish")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void offShelfCannotBePublishedOrUnpublished() throws Exception {
        setStatus(PatternStatus.OFF_SHELF);

        action(authorToken, "publish")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATTERN_STATUS_INVALID"));
        action(authorToken, "unpublish")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATTERN_STATUS_INVALID"));

        assertThat(dbStatus()).isEqualTo(PatternStatus.OFF_SHELF.code());
    }

    @Test
    void emptyDraftCannotBePublished() throws Exception {
        jdbc.update("UPDATE pattern SET bead_count = 0, color_count = 0 WHERE id = ?", patternId);

        action(authorToken, "publish")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATTERN_EMPTY"));
        assertThat(dbStatus()).isEqualTo(PatternStatus.DRAFT.code());
    }

    @Test
    void publishSqlRefusesEmptyPatternEvenIfJavaCheckWasBypassed() {
        // 模拟并发：Java 检查时还不是空图纸，UPDATE 之前刚被保存成空图纸。SQL 条件本身要挡住
        jdbc.update("UPDATE pattern SET bead_count = 0 WHERE id = ?", patternId);

        int rows = patternMapper.updateStatus(patternId, 1L, PatternStatus.DRAFT, PatternStatus.PUBLISHED, true);

        assertThat(rows).isZero();
        assertThat(dbStatus()).isEqualTo(PatternStatus.DRAFT.code());
    }

    @Test
    void statusSqlRequiresExpectedFromStatus() {
        // 模拟并发：检查时是草稿，UPDATE 之前被平台下架。from = DRAFT 的条件要挡住，不能把它发布出去
        setStatus(PatternStatus.OFF_SHELF);

        int rows = patternMapper.updateStatus(patternId, 1L, PatternStatus.DRAFT, PatternStatus.PUBLISHED, true);

        assertThat(rows).isZero();
        assertThat(dbStatus()).isEqualTo(PatternStatus.OFF_SHELF.code());
    }

    @Test
    void otherUserGets404OnDraftAnd403OnPublished() throws Exception {
        action(otherToken, "publish")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));
        assertThat(dbStatus()).isEqualTo(PatternStatus.DRAFT.code());

        setStatus(PatternStatus.PUBLISHED);
        action(otherToken, "unpublish")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PATTERN_FORBIDDEN"));
        assertThat(dbStatus()).isEqualTo(PatternStatus.PUBLISHED.code());
    }

    @Test
    void deletedPatternIsNotFound() throws Exception {
        jdbc.update("UPDATE pattern SET deleted = 1 WHERE id = ?", patternId);
        action(authorToken, "publish").andExpect(status().isNotFound());
    }

    @Test
    void requiresLogin() throws Exception {
        mvc.perform(post("/patterns/{id}/publish", patternId)).andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentPublishesAllSucceed() throws Exception {
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return action(authorToken, "publish").andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : results) {
            statuses.add(f.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();

        // 只有一个请求真正改了状态，其余走幂等分支，都应该是 200
        assertThat(statuses).containsOnly(200);
        assertThat(dbStatus()).isEqualTo(PatternStatus.PUBLISHED.code());
    }

    private ResultActions action(String token, String name) throws Exception {
        return mvc.perform(post("/patterns/{id}/" + name, patternId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private void setStatus(PatternStatus status) {
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", status.code(), patternId);
    }

    /** 按字符串读，避免 JDBC 按时区换算 DATETIME。 */
    private String publishTime() {
        return jdbc.queryForObject("SELECT CAST(publish_time AS CHAR) FROM pattern WHERE id = ?", String.class, patternId);
    }

    private int dbStatus() {
        return jdbc.queryForObject("SELECT status FROM pattern WHERE id = ?", Integer.class, patternId);
    }
}
