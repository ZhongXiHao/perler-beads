package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.pattern.PatternRefService;
import com.cshlands.perler_beads.api.shop.ShopService;
import com.cshlands.perler_beads.api.user.UserService;
import com.jayway.jsonpath.JsonPath;

/**
 * GET /posts。
 * <p>
 * 帖子和图纸都直接用 SQL 插入，作者是种子用户 1、2，店铺用种子数据里的店铺 1。库里还有别的帖子，
 * 所以断言时只看本测试建的帖子（标题前缀同 {@link PostCreateIntegrationTest}），total 和库里按同样条件数出来的数比较。
 * 三个 Service 用 spy：走真实逻辑，只用来数调用次数。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostListIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;

    @MockitoSpyBean
    private UserService userService;
    @MockitoSpyBean
    private PatternRefService patternRefService;
    @MockitoSpyBean
    private ShopService shopService;

    private String user2;

    @BeforeEach
    void login() {
        user2 = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        PostCreateIntegrationTest.cleanUp(jdbc, redis);
        sessions.remove(user2);
    }

    // ---------------------------------------------------------------- 筛选

    @Test
    void withoutFiltersListsAllUndeletedPostsNewestFirst() throws Exception {
        long first = post(1, PostType.SHOWCASE, null, null);
        long second = post(2, PostType.SHOP_VISIT, null, 1L);
        long deleted = post(1, PostType.SHOWCASE, null, null);
        long third = post(1, PostType.SHOWCASE, null, null);
        jdbc.update("UPDATE post SET deleted = 1 WHERE id = ?", deleted);

        // 匿名访问
        String body = getJson(get("/posts").param("size", "50"), null);

        assertThat(ourIds(body)).containsExactly(third, second, first);
        assertThat(total(body)).isEqualTo(countInDb("deleted = 0"));
    }

    @Test
    void orderFollowsIdNotCreateTime() throws Exception {
        long first = post(1, PostType.SHOWCASE, null, null);
        long second = post(1, PostType.SHOWCASE, null, null);
        jdbc.update("UPDATE post SET create_time = NOW() + INTERVAL 1 HOUR WHERE id = ?", first);

        assertThat(ourIds(getJson(get("/posts").param("size", "50"), null))).containsExactly(second, first);
    }

    @Test
    void filtersByTypeOnly() throws Exception {
        long showcase1 = post(1, PostType.SHOWCASE, null, null);
        post(1, PostType.SHOP_VISIT, null, 1L);
        long showcase2 = post(2, PostType.SHOWCASE, null, null);

        String body = getJson(get("/posts").param("type", "SHOWCASE").param("size", "50"), null);

        assertThat(ourIds(body)).containsExactly(showcase2, showcase1);
        assertThat(total(body)).isEqualTo(countInDb("deleted = 0 AND type = 2"));
    }

    @Test
    void filtersByAuthorOnly() throws Exception {
        long showcase = post(1, PostType.SHOWCASE, null, null);
        long visit = post(1, PostType.SHOP_VISIT, null, 1L);
        post(2, PostType.SHOWCASE, null, null);

        String body = getJson(get("/posts").param("authorId", "1").param("size", "50"), null);

        assertThat(ourIds(body)).containsExactly(visit, showcase);
        assertThat(total(body)).isEqualTo(countInDb("deleted = 0 AND user_id = 1"));
    }

    @Test
    void filtersByTypeAndAuthor() throws Exception {
        long expected = post(1, PostType.SHOP_VISIT, null, 1L);
        post(1, PostType.SHOWCASE, null, null);
        post(2, PostType.SHOP_VISIT, null, 1L);

        String body = getJson(get("/posts").param("type", "SHOP_VISIT").param("authorId", "1").param("size", "50"), null);

        assertThat(ourIds(body)).containsExactly(expected);
        assertThat(total(body)).isEqualTo(countInDb("deleted = 0 AND type = 3 AND user_id = 1"));
    }

    @Test
    void invalidFilterValuesAreBadRequest() throws Exception {
        mvc.perform(get("/posts").param("type", "WHATEVER")).andExpect(status().isBadRequest());
        mvc.perform(get("/posts").param("authorId", "abc")).andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- 分页

    @Test
    void paginatesWithoutGapsOrDuplicates() throws Exception {
        long p1 = post(1, PostType.SHOWCASE, null, null);
        long p2 = post(1, PostType.SHOWCASE, null, null);
        long p3 = post(1, PostType.SHOWCASE, null, null);
        long p4 = post(1, PostType.SHOWCASE, null, null);
        long p5 = post(1, PostType.SHOWCASE, null, null);

        String page1 = getJson(get("/posts").param("page", "1").param("size", "2"), null);
        String page2 = getJson(get("/posts").param("page", "2").param("size", "2"), null);

        assertThat(ourIds(page1)).containsExactly(p5, p4);
        assertThat(ourIds(page2)).containsExactly(p3, p2).doesNotContain(p1);
        assertThat(total(page1)).isEqualTo(total(page2)).isEqualTo(countInDb("deleted = 0"));
    }

    @Test
    void emptyPageReturns200WithNoItems() throws Exception {
        post(1, PostType.SHOWCASE, null, null);

        // 页码超出范围：没有数据，但 total 照常
        String farPage = getJson(get("/posts").param("page", "100000"), null);
        assertThat((List<?>) JsonPath.read(farPage, "$.items")).isEmpty();
        assertThat(total(farPage)).isEqualTo(countInDb("deleted = 0"));

        String unknownAuthor = getJson(get("/posts").param("authorId", "999999999"), null);
        assertThat((List<?>) JsonPath.read(unknownAuthor, "$.items")).isEmpty();
        assertThat(total(unknownAuthor)).isZero();
    }

    // ---------------------------------------------------------------- 补全

    @Test
    void itemsCarryTheSameFieldsAsDetail() throws Exception {
        long patternId = PostCreateIntegrationTest.pattern(jdbc, "list", 2, 1, false);
        long withPattern = post(1, PostType.SHOWCASE, patternId, null);
        long withBoth = post(2, PostType.SHOP_VISIT, patternId, 1L);
        long withNeither = post(1, PostType.SHOWCASE, null, null);
        // 每一列都给不同的值：列错位时读到的值就不对
        jdbc.update("UPDATE post SET content = '正文', images = ?, liked = 7, comments = 3 WHERE id = ?",
                PostCreateIntegrationTest.IMG1, withPattern);

        String body = getJson(get("/posts").param("size", "50"), null);

        for (long id : List.of(withPattern, withBoth, withNeither)) {
            Map<String, Object> detail = JsonPath.read(getJson(get("/posts/{id}", id), null), "$");
            assertThat(item(body, id)).isEqualTo(detail);
        }
        assertThat(item(body, withPattern))
                .containsEntry("title", PostCreateIntegrationTest.TITLE_PREFIX + "list")
                .containsEntry("content", "正文")
                .containsEntry("images", List.of(PostCreateIntegrationTest.IMG1))
                .containsEntry("likeCount", 7)
                .containsEntry("commentCount", 3)
                .containsEntry("shop", null);
        assertThat(item(body, withNeither)).containsEntry("pattern", null).containsEntry("images", List.of());
        assertThat((String) JsonPath.read(getJson(get("/posts/{id}", withBoth), null), "$.author.nickName"))
                .isEqualTo("像素画师");
    }

    @Test
    void patternCardDependsOnViewer() throws Exception {
        long draft = PostCreateIntegrationTest.pattern(jdbc, "draft", 2, 0, false);
        long removed = PostCreateIntegrationTest.pattern(jdbc, "removed", 2, 1, true);
        long post1 = post(1, PostType.SHOWCASE, draft, null);
        long post2 = post(1, PostType.SHOWCASE, removed, null);

        String anonymous = getJson(get("/posts").param("size", "50"), null);
        assertThat(patternState(anonymous, post1)).isEqualTo("HIDDEN");
        assertThat(patternState(anonymous, post2)).isEqualTo("DELETED");

        String patternAuthor = getJson(get("/posts").param("size", "50"), user2);
        assertThat(patternState(patternAuthor, post1)).isEqualTo("VISIBLE");
        assertThat(patternState(patternAuthor, post2)).isEqualTo("DELETED");
    }

    @Test
    void relatedDataIsLoadedInOneBatchPerModule() throws Exception {
        long pattern1 = PostCreateIntegrationTest.pattern(jdbc, "batch1", 2, 1, false);
        long pattern2 = PostCreateIntegrationTest.pattern(jdbc, "batch2", 2, 1, false);
        post(1, PostType.SHOWCASE, pattern1, null);
        post(2, PostType.SHOP_VISIT, pattern2, 1L);
        post(1, PostType.SHOP_VISIT, pattern1, 1L);

        getJson(get("/posts").param("size", "50"), null);

        verify(userService, times(1)).getBriefByIds(any());
        verify(patternRefService, times(1)).getRefsByIds(any(), any());
        verify(shopService, times(1)).getBriefByIds(any());
    }

    @Test
    void brokenReferenceIsInternalServerError() throws Exception {
        post(1, PostType.SHOWCASE, 999_999_999L, null);

        mvc.perform(get("/posts").param("size", "50")).andExpect(status().isInternalServerError());
    }

    // ---------------------------------------------------------------- 工具方法

    private String getJson(MockHttpServletRequestBuilder request, String token) throws Exception {
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /** 响应 items 里本测试建的帖子 id，保持响应里的顺序。 */
    private static List<Long> ourIds(String body) {
        List<Number> ids = JsonPath.read(body,
                "$.items[?(@.title =~ /" + PostCreateIntegrationTest.TITLE_PREFIX + ".*/)].id");
        return ids.stream().map(Number::longValue).toList();
    }

    private static Map<String, Object> item(String body, long id) {
        List<Map<String, Object>> found = JsonPath.read(body, "$.items[?(@.id == " + id + ")]");
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    private static Object patternState(String body, long postId) {
        return ((Map<?, ?>) item(body, postId).get("pattern")).get("state");
    }

    private static long total(String body) {
        return ((Number) JsonPath.read(body, "$.total")).longValue();
    }

    private long countInDb(String where) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM post WHERE " + where, Long.class);
    }

    private long post(long userId, PostType type, Long patternId, Long shopId) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO post (user_id, type, pattern_id, shop_id, title) VALUES (?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setInt(2, type.code());
            ps.setObject(3, patternId);
            ps.setObject(4, shopId);
            ps.setString(5, PostCreateIntegrationTest.TITLE_PREFIX + "list");
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
