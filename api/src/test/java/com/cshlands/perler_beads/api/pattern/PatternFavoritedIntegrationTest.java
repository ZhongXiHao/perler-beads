package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * 详情和公开列表里的 favorited。
 * <p>
 * 图纸通过接口新建（标题前缀 it-favd-），收藏行直接用 SQL 插入，不经过收藏接口，只测 favorited 怎么读出来。
 * 种子用户 1 是作者，用户 2、3 是收藏者。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternFavoritedIntegrationTest {

    private static final String TITLE_PREFIX = "it-favd-";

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

    private final List<String> tokens = new ArrayList<>();
    private String user1;
    private String user2;
    private String user3;

    @BeforeEach
    void setUp() {
        user1 = login(1);
        user2 = login(2);
        user3 = login(3);
    }

    @AfterEach
    void cleanUp() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", Long.class, TITLE_PREFIX + "%");
        for (Long id : ids) {
            jdbc.update("DELETE FROM favorite WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_color WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", id);
            redis.opsForZSet().remove(PatternHotRank.HOT_RANK_KEY, String.valueOf(id));
            jdbc.update("DELETE FROM pattern WHERE id = ?", id);
            redis.delete(List.of("cache:pattern:" + id, "cache:pattern:data:" + id, "cache:pattern:stat:" + id));   // GET 写入的缓存
        }
        tokens.forEach(sessions::remove);
    }

    // ---------------------------------------------------------------- 详情

    @Test
    void detailFavoritedIsPerViewer() throws Exception {
        long id = createPublished(user1, "detail");
        addFavorite(2, id);

        assertThat(detailFavorited(user2, id)).isTrue();
        // 别人收藏过不算：只看当前用户自己有没有收藏
        assertThat(detailFavorited(user1, id)).isFalse();
        assertThat(detailFavorited(user3, id)).isFalse();
        // 匿名一律 false，即使有人收藏过
        assertThat(detailFavorited(null, id)).isFalse();
    }

    @Test
    void detailFavoritedForAuthorWhoFavoritedOwnPattern() throws Exception {
        long id = createPublished(user1, "own");
        addFavorite(1, id);

        assertThat(detailFavorited(user1, id)).isTrue();
        assertThat(detailFavorited(user2, id)).isFalse();
    }

    @Test
    void writeResponsesCarryFavorited() throws Exception {
        // 新建、发布、撤回返回的详情走同一套组装，也带 favorited
        mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody("write")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.favorited").value(false));
        long id = jdbc.queryForObject("SELECT id FROM pattern WHERE title = ?", Long.class, TITLE_PREFIX + "write");
        addFavorite(1, id);   // 撤回后收藏记录保留，作者之前收藏过的情况

        mvc.perform(post("/patterns/{id}/publish", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + user1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorited").value(true));
        mvc.perform(post("/patterns/{id}/unpublish", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + user1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorited").value(true));
    }

    // ---------------------------------------------------------------- 公开列表

    @Test
    void listFavoritedIsPerItemAndPerViewer() throws Exception {
        long a = createPublished(user1, "a");
        long b = createPublished(user1, "b");
        long c = createPublished(user1, "c");
        addFavorite(2, a);
        addFavorite(2, c);
        addFavorite(3, b);

        Map<Long, Boolean> forUser2 = listFavorited(user2);
        assertThat(forUser2).containsEntry(a, true).containsEntry(b, false).containsEntry(c, true);

        Map<Long, Boolean> forUser3 = listFavorited(user3);
        assertThat(forUser3).containsEntry(a, false).containsEntry(b, true).containsEntry(c, false);

        // 作者自己没收藏：别人收藏过不能算到他头上
        assertThat(listFavorited(user1)).containsEntry(a, false).containsEntry(b, false).containsEntry(c, false);
    }

    @Test
    void listFavoritedIsAlwaysFalseForAnonymous() throws Exception {
        long a = createPublished(user1, "anon-a");
        long b = createPublished(user1, "anon-b");
        addFavorite(2, a);
        addFavorite(3, b);

        assertThat(listFavorited(null)).containsEntry(a, false).containsEntry(b, false);
    }

    @Test
    void emptyPageWhenLoggedInReturns200() throws Exception {
        // 登录时空页不能拿空集合去查收藏（IN () 是非法 SQL）
        createPublished(user1, "far");

        mvc.perform(get("/patterns").param("page", "100000").header(HttpHeaders.AUTHORIZATION, "Bearer " + user2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    // ---------------------------------------------------------------- 工具

    private String login(long userId) {
        String token = sessions.create(new LoginUser(userId, "用户" + userId, "", LoginUser.ROLE_USER));
        tokens.add(token);
        return token;
    }

    private String createBody(String title) throws Exception {
        return json.writeValueAsString(Map.of(
                "title", TITLE_PREFIX + title,
                "width", 1,
                "height", 1,
                "brand", "MARD",
                "palette", List.of(1),
                "grid", "AQ=="));
    }

    /** 新建后通过接口发布。 */
    private long createPublished(String token, String title) throws Exception {
        String response = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(title)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(response, "$.id")).longValue();
        mvc.perform(post("/patterns/{id}/publish", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
        return id;
    }

    private void addFavorite(long userId, long patternId) {
        jdbc.update("INSERT INTO favorite (user_id, pattern_id) VALUES (?, ?)", userId, patternId);
    }

    private String getJson(MockHttpServletRequestBuilder request, String token) throws Exception {
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private boolean detailFavorited(String token, long id) throws Exception {
        return JsonPath.read(getJson(get("/patterns/{id}", id), token), "$.favorited");
    }

    /** 公开列表第一页（50 条）里本测试建的图纸的 favorited，按 id 取。 */
    private Map<Long, Boolean> listFavorited(String token) throws Exception {
        String body = getJson(get("/patterns").param("size", "50"), token);
        List<Map<String, Object>> items = JsonPath.read(body, "$.items[?(@.title =~ /" + TITLE_PREFIX + ".*/)]");
        Map<Long, Boolean> result = new java.util.HashMap<>();
        for (Map<String, Object> item : items) {
            result.put(((Number) item.get("id")).longValue(), (Boolean) item.get("favorited"));
        }
        return result;
    }
}
