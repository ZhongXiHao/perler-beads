package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.Base64;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * PUT /patterns/{id}：乐观锁、写权限、只改内容不改状态。
 * 作者是种子用户 1，其他用户是种子用户 2。每个用例先建一张 1×1 的草稿（palette [1]，grid [1]，version 0）。
 * 用到的色号（MARD）：1 = A1，142 = F5，190 = H7。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternUpdateIntegrationTest {

    private static final String TITLE_PREFIX = "it-update-";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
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

        Map<String, Object> body = content("original", 1, 1, List.of(1), new byte[]{1});
        String response = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(body)))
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
        }
        sessions.remove(authorToken);
        sessions.remove(otherToken);
    }

    @Test
    void authorSavesContentAndVersionIncrements() throws Exception {
        // 改成 2×1，palette 换成 [H7, F5]，grid [1, 2]
        update(authorToken, withVersion(content("edited", 2, 1, List.of(190, 142), new byte[]{1, 2}), 0))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value(TITLE_PREFIX + "edited"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.width").value(2))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.beadCount").value(2))
                .andExpect(jsonPath("$.colorCount").value(2))
                .andExpect(jsonPath("$.palette[0].code").value("H7"))
                .andExpect(jsonPath("$.palette[1].code").value("F5"))
                .andExpect(jsonPath("$.grid").value(Base64.getEncoder().encodeToString(new byte[]{1, 2})));

        // pattern_color 被整体替换：旧的 A1 没了，只剩 H7、F5 各 1
        assertThat(colorUsage()).containsExactlyInAnyOrderEntriesOf(Map.of(190, 1, 142, 1));
    }

    @Test
    void staleVersionIsRejectedAndNothingChanges() throws Exception {
        update(authorToken, withVersion(content("first", 1, 1, List.of(1), new byte[]{1}), 0))
                .andExpect(status().isOk());

        // 另一个窗口还拿着 version 0
        update(authorToken, withVersion(content("second", 1, 1, List.of(142), new byte[]{1}), 0))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATTERN_VERSION_CONFLICT"));

        assertThat(dbTitleAndVersion()).isEqualTo(Map.of("title", TITLE_PREFIX + "first", "version", 1));
        assertThat(colorUsage()).containsExactlyEntriesOf(Map.of(1, 1));
    }

    @Test
    void concurrentSavesWithSameVersionLetExactlyOneWin() throws Exception {
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Map<String, Object> body = withVersion(content("race-" + i, 1, 1, List.of(1), new byte[]{1}), 0);
            results.add(pool.submit(() -> {
                start.await();
                return update(authorToken, body).andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : results) {
            statuses.add(f.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();

        // 恰好一个成功，其余都是 409，不能出现 500
        assertThat(statuses).containsOnly(200, 409);
        assertThat(statuses).filteredOn(s -> s == 200).hasSize(1);
        assertThat(dbTitleAndVersion().get("version")).isEqualTo(1);
    }

    @Test
    void statusIsNotChangedByPut() throws Exception {
        setStatus(PatternStatus.PUBLISHED);
        Map<String, Object> body = withVersion(content("still-published", 1, 1, List.of(1), new byte[]{1}), 0);
        body.put("status", "DRAFT");   // 不在请求结构里，应被忽略

        update(authorToken, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    @Test
    void draftCanBeSavedEmpty() throws Exception {
        update(authorToken, withVersion(content("empty-draft", 1, 1, List.of(1), new byte[]{0}), 0))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.beadCount").value(0))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void publishedCannotBeSavedEmpty() throws Exception {
        setStatus(PatternStatus.PUBLISHED);

        update(authorToken, withVersion(content("empty-published", 1, 1, List.of(1), new byte[]{0}), 0))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATTERN_EMPTY"));
        assertThat(dbTitleAndVersion()).isEqualTo(Map.of("title", TITLE_PREFIX + "original", "version", 0));
    }

    @Test
    void updateSqlRefusesEmptyContentOnPublishedEvenIfJavaCheckWasBypassed() {
        // 模拟并发：Java 检查时还是草稿，UPDATE 之前刚被发布。SQL 条件本身要挡住空内容
        setStatus(PatternStatus.PUBLISHED);
        UpdatePattern empty = new UpdatePattern(1L, TITLE_PREFIX + "race-empty", 1, 1,
                BeadSize.STANDARD, "MARD", PatternStyle.UNCATEGORIZED, 0, 0, 0);

        int rows = patternMapper.updatePattern(patternId, empty, PatternStatus.PUBLISHED);

        assertThat(rows).isZero();
        assertThat(dbTitleAndVersion()).isEqualTo(Map.of("title", TITLE_PREFIX + "original", "version", 0));
    }

    @Test
    void otherUserGets404OnDraftAnd403OnPublished() throws Exception {
        Map<String, Object> body = withVersion(content("hijack", 1, 1, List.of(1), new byte[]{1}), 0);

        update(otherToken, body)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));

        setStatus(PatternStatus.PUBLISHED);
        update(otherToken, body)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PATTERN_FORBIDDEN"));

        assertThat(dbTitleAndVersion()).isEqualTo(Map.of("title", TITLE_PREFIX + "original", "version", 0));
    }

    @Test
    void deletedPatternIsNotFound() throws Exception {
        jdbc.update("UPDATE pattern SET deleted = 1 WHERE id = ?", patternId);
        update(authorToken, withVersion(content("ghost", 1, 1, List.of(1), new byte[]{1}), 0))
                .andExpect(status().isNotFound());
    }

    @Test
    void resizingRequiresMatchingGrid() throws Exception {
        // 宽度改成 2，但 grid 还是 1 格
        update(authorToken, withVersion(content("bad-size", 2, 1, List.of(1), new byte[]{1}), 0))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PATTERN_GRID_INVALID"));
        assertThat(dbTitleAndVersion().get("version")).isEqualTo(0);
    }

    @Test
    void missingVersionFailsValidation() throws Exception {
        update(authorToken, content("no-version", 1, 1, List.of(1), new byte[]{1}))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.errors[0].field").value("version"));
    }

    @Test
    void requiresLogin() throws Exception {
        mvc.perform(put("/patterns/{id}", patternId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(withVersion(content("anon", 1, 1, List.of(1), new byte[]{1}), 0))))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions update(String token, Map<String, Object> body) throws Exception {
        return mvc.perform(put("/patterns/{id}", patternId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    private void setStatus(PatternStatus status) {
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", status.code(), patternId);
    }

    private Map<String, Object> dbTitleAndVersion() {
        return jdbc.queryForMap("SELECT title, version FROM pattern WHERE id = ?", patternId)
                .entrySet().stream()
                .collect(HashMap::new,
                        (m, e) -> m.put(e.getKey(), e.getValue() instanceof Number n ? n.intValue() : e.getValue()),
                        HashMap::putAll);
    }

    private Map<Integer, Integer> colorUsage() {
        Map<Integer, Integer> usage = new HashMap<>();
        jdbc.query("SELECT color_id, cnt FROM pattern_color WHERE pattern_id = ?",
                rs -> {
                    usage.put(rs.getInt(1), rs.getInt(2));
                }, patternId);
        return usage;
    }

    private static Map<String, Object> content(String title, int width, int height, List<Integer> palette, byte[] grid) {
        Map<String, Object> body = new HashMap<>();
        body.put("title", TITLE_PREFIX + title);
        body.put("width", width);
        body.put("height", height);
        body.put("brand", "MARD");
        body.put("palette", palette);
        body.put("grid", Base64.getEncoder().encodeToString(grid));
        return body;
    }

    private static Map<String, Object> withVersion(Map<String, Object> body, int version) {
        body.put("version", version);
        return body;
    }
}
