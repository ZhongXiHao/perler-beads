package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * GET /patterns/mine 和 GET /patterns。
 * <p>
 * 库里可能还有别人建的图纸，所以断言时只看本测试建的图纸（标题前缀 it-list-），total 和库里按同样条件数出来的数比较。
 * 用户 1 和用户 2 是种子用户。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternListIntegrationTest {

    private static final String TITLE_PREFIX = "it-list-";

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

    private String user1;
    private String user2;

    @BeforeEach
    void login() {
        user1 = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        user2 = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", Long.class, TITLE_PREFIX + "%");
        for (Long id : ids) {
            jdbc.update("DELETE FROM favorite WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_color WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern WHERE id = ?", id);
            // 撤回再发布的用例经过发布接口，会写热门榜
            redis.opsForZSet().remove(PatternHotRank.HOT_RANK_KEY, String.valueOf(id));
        }
        sessions.remove(user1);
        sessions.remove(user2);
    }

    // ---------------------------------------------------------------- 我的图纸

    @Test
    void mineListsOwnNonDeletedPatternsWithAllStatuses() throws Exception {
        long draft = create(user1, "mine-draft");
        long published = create(user1, "mine-published");
        long offShelf = create(user1, "mine-offshelf");
        long deleted = create(user1, "mine-deleted");
        long others = create(user2, "others");
        setStatus(published, PatternStatus.PUBLISHED);
        setStatus(offShelf, PatternStatus.OFF_SHELF);
        jdbc.update("UPDATE pattern SET deleted = 1 WHERE id = ?", deleted);

        String body = getJson(get("/patterns/mine").param("size", "50"), user1);

        assertThat(ourIds(body)).containsExactlyInAnyOrder(draft, published, offShelf)
                .doesNotContain(deleted, others);
        assertThat(total(body)).isEqualTo(countInDb("user_id = 1 AND deleted = 0"));
        // 「我的图纸」不带作者
        assertThat((List<?>) JsonPath.read(body, "$.items[?(@.author)]")).isEmpty();
    }

    @Test
    void mineFiltersByStatus() throws Exception {
        long draft = create(user1, "f-draft");
        long published = create(user1, "f-published");
        setStatus(published, PatternStatus.PUBLISHED);

        String onlyPublished = getJson(get("/patterns/mine").param("status", "PUBLISHED"), user1);
        assertThat(ourIds(onlyPublished)).containsExactly(published);
        assertThat(total(onlyPublished)).isEqualTo(countInDb("user_id = 1 AND deleted = 0 AND status = 1"));

        String onlyDraft = getJson(get("/patterns/mine").param("status", "DRAFT"), user1);
        assertThat(ourIds(onlyDraft)).containsExactly(draft);
    }

    @Test
    void mineIsOrderedByUpdateTimeDesc() throws Exception {
        long older = create(user1, "o-older");
        long newer = create(user1, "o-newer");
        // 让先建的那张最近被修改过
        jdbc.update("UPDATE pattern SET update_time = NOW() + INTERVAL 1 HOUR WHERE id = ?", older);

        String body = getJson(get("/patterns/mine").param("size", "50"), user1);
        assertThat(ourIds(body)).containsExactly(older, newer);
    }

    @Test
    void beingFavoritedDoesNotReorderMine() throws Exception {
        long older = create(user1, "f-older");
        long newer = create(user1, "f-newer");
        setStatus(older, PatternStatus.PUBLISHED);
        // 两张的 update_time 都写明，且都早于现在：收藏如果刷新了 update_time，older 就会排到最前面
        jdbc.update("UPDATE pattern SET update_time = UTC_TIMESTAMP() - INTERVAL 2 HOUR WHERE id = ?", older);
        jdbc.update("UPDATE pattern SET update_time = UTC_TIMESTAMP() - INTERVAL 1 HOUR WHERE id = ?", newer);

        mvc.perform(put("/patterns/{id}/favorite", older).header(HttpHeaders.AUTHORIZATION, "Bearer " + user2))
                .andExpect(status().isOk());

        String body = getJson(get("/patterns/mine").param("size", "50"), user1);
        assertThat(ourIds(body)).containsExactly(newer, older);
    }

    @Test
    void minePaginates() throws Exception {
        long first = create(user1, "p-1");
        long second = create(user1, "p-2");
        long third = create(user1, "p-3");   // 时间相同时按 id 倒序：third、second、first

        String page1 = getJson(get("/patterns/mine").param("page", "1").param("size", "2"), user1);
        String page2 = getJson(get("/patterns/mine").param("page", "2").param("size", "2"), user1);

        assertThat(ourIds(page1)).containsExactly(third, second);
        assertThat(ourIds(page2)).containsExactly(first);
        assertThat(total(page1)).isEqualTo(total(page2)).isEqualTo(countInDb("user_id = 1 AND deleted = 0"));
    }

    @Test
    void mineRejectsUnknownStatus() throws Exception {
        mvc.perform(get("/patterns/mine").param("status", "WHATEVER").header(HttpHeaders.AUTHORIZATION, "Bearer " + user1))
                .andExpect(status().isBadRequest());
    }

    @Test
    void mineRequiresLogin() throws Exception {
        mvc.perform(get("/patterns/mine")).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- 公开列表

    @Test
    void publishedListContainsOnlyPublishedWithAuthors() throws Exception {
        long mine = create(user1, "pub-1");
        long others = create(user2, "pub-2");
        long draft = create(user1, "pub-draft");
        long offShelf = create(user1, "pub-offshelf");
        long deleted = create(user1, "pub-deleted");
        setStatus(mine, PatternStatus.PUBLISHED);
        setStatus(others, PatternStatus.PUBLISHED);
        setStatus(offShelf, PatternStatus.OFF_SHELF);
        setStatus(deleted, PatternStatus.PUBLISHED);
        jdbc.update("UPDATE pattern SET deleted = 1 WHERE id = ?", deleted);

        // 匿名访问
        String body = getJson(get("/patterns").param("size", "50"), null);

        assertThat(ourIds(body)).containsExactlyInAnyOrder(mine, others).doesNotContain(draft, offShelf, deleted);
        // total 只数已发布且未删除的，不能把草稿算进去
        assertThat(total(body)).isEqualTo(countInDb("status = 1 AND deleted = 0"));

        List<Map<String, Object>> authorOfOthers = JsonPath.read(body, "$.items[?(@.id == " + others + ")].author");
        assertThat(authorOfOthers.getFirst()).containsEntry("id", 2).containsEntry("nickName", "像素画师");
        // 列表只含已发布，不带 status
        assertThat((List<?>) JsonPath.read(body, "$.items[?(@.status)]")).isEmpty();
    }

    @Test
    void publishedListIsOrderedByFirstPublishTimeDesc() throws Exception {
        long draftedEarly = create(user1, "t-drafted-early");
        long draftedLate = create(user2, "t-drafted-late");
        setStatus(draftedEarly, PatternStatus.PUBLISHED);
        setStatus(draftedLate, PatternStatus.PUBLISHED);
        // 先建的草稿画了一天、最后才发布：按首次发布时间排在前面，不看创建时间和修改时间
        jdbc.update("UPDATE pattern SET create_time = UTC_TIMESTAMP() - INTERVAL 1 DAY, "
                + "publish_time = UTC_TIMESTAMP() - INTERVAL 1 MINUTE WHERE id = ?", draftedEarly);
        jdbc.update("UPDATE pattern SET publish_time = UTC_TIMESTAMP() - INTERVAL 1 HOUR, "
                + "update_time = UTC_TIMESTAMP() + INTERVAL 1 HOUR WHERE id = ?", draftedLate);

        String body = getJson(get("/patterns").param("size", "50"), null);
        assertThat(ourIds(body)).containsExactly(draftedEarly, draftedLate);
    }

    @Test
    void republishDoesNotMovePatternToTheTop() throws Exception {
        long first = create(user1, "r-first");
        long second = create(user1, "r-second");
        setStatus(first, PatternStatus.PUBLISHED);
        setStatus(second, PatternStatus.PUBLISHED);
        jdbc.update("UPDATE pattern SET publish_time = UTC_TIMESTAMP() - INTERVAL 2 HOUR WHERE id = ?", first);
        jdbc.update("UPDATE pattern SET publish_time = UTC_TIMESTAMP() - INTERVAL 1 HOUR WHERE id = ?", second);

        // 先发布的那张撤回再发布：首次发布时间不变，仍排在后面
        mvc.perform(post("/patterns/{id}/unpublish", first).header(HttpHeaders.AUTHORIZATION, "Bearer " + user1))
                .andExpect(status().isOk());
        mvc.perform(post("/patterns/{id}/publish", first).header(HttpHeaders.AUTHORIZATION, "Bearer " + user1))
                .andExpect(status().isOk());

        String body = getJson(get("/patterns").param("size", "50"), null);
        assertThat(ourIds(body)).containsExactly(second, first);
    }

    @Test
    void publishedListCarriesPublishTimeButMineDoesNot() throws Exception {
        long id = create(user1, "pt");
        setStatus(id, PatternStatus.PUBLISHED);
        String inDb = jdbc.queryForObject("SELECT CAST(publish_time AS CHAR) FROM pattern WHERE id = ?", String.class, id);

        String published = getJson(get("/patterns").param("size", "50"), null);
        List<String> times = JsonPath.read(published, "$.items[?(@.id == " + id + ")].publishTime");
        assertThat(times).containsExactly(inDb.replace(' ', 'T') + "Z");

        // 「我的图纸」按修改时间排，不带 publishTime
        String mine = getJson(get("/patterns/mine").param("size", "50"), user1);
        assertThat((List<?>) JsonPath.read(mine, "$.items[?(@.publishTime)]")).isEmpty();
    }

    @Test
    void emptyPageReturns200WithNoItems() throws Exception {
        long id = create(user1, "far");
        setStatus(id, PatternStatus.PUBLISHED);

        String body = getJson(get("/patterns").param("page", "100000"), null);

        assertThat((List<?>) JsonPath.read(body, "$.items")).isEmpty();
        assertThat(total(body)).isEqualTo(countInDb("status = 1 AND deleted = 0"));
    }

    // ---------------------------------------------------------------- 工具方法

    private long create(String token, String title) throws Exception {
        String response = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", TITLE_PREFIX + title,
                                "width", 1,
                                "height", 1,
                                "brand", "MARD",
                                "palette", List.of(1),
                                "grid", "AQ=="))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    private String getJson(MockHttpServletRequestBuilder request, String token) throws Exception {
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /** 响应 items 里本测试建的图纸 id，保持响应里的顺序。 */
    private static List<Long> ourIds(String body) {
        List<Number> ids = JsonPath.read(body, "$.items[?(@.title =~ /" + TITLE_PREFIX + ".*/)].id");
        return ids.stream().map(Number::longValue).toList();
    }

    private static long total(String body) {
        return ((Number) JsonPath.read(body, "$.total")).longValue();
    }

    private long countInDb(String where) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM pattern WHERE " + where, Long.class);
    }

    /** 和发布接口一样：改成已发布、平台下架时补上首次发布时间（已有就不改）。公开列表按它排序。 */
    private void setStatus(long id, PatternStatus status) {
        jdbc.update("UPDATE pattern SET status = ?, publish_time = IF(? = 0, publish_time, "
                + "COALESCE(publish_time, UTC_TIMESTAMP())) WHERE id = ?", status.code(), status.code(), id);
    }
}
