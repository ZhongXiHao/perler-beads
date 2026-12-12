package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashMap;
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
import org.springframework.http.MediaType;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * POST /posts 和 GET /posts/{id}。
 * <p>
 * 种子用户 1 发帖，用户 2 作为其他人。引用的图纸直接用 SQL 插入 pattern 行（帖子只用到卡片字段，不需要 pattern_data），
 * 店铺用种子数据里的店铺 1。帖子和图纸的标题都带前缀 it-post-，测试结束后按前缀删除。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostCreateIntegrationTest {

    static final String TITLE_PREFIX = "it-post-";
    static final String IMG1 = "/api/uploads/2026/11/3f2a9c1e0b7d4e8a9c6b5d4e3f2a1b0c.jpg";
    static final String IMG2 = "/api/uploads/2026/11/0123456789abcdef0123456789abcdef.png";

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
        cleanUp(jdbc, redis);
        sessions.remove(user1);
        sessions.remove(user2);
    }

    /** 图纸模块的 PatternHotRank 是 package-private，这里只能写 key 本身。 */
    private static final String PATTERN_HOT_RANK_KEY = "rank:pattern:hot";

    /** 删除本测试类前缀的帖子和图纸；帖子先从热门榜和粉丝的收件箱移除（发帖、点赞、评论都会写榜单，发帖会推送收件箱）。 */
    static void cleanUp(JdbcTemplate jdbc, StringRedisTemplate redis) {
        Object[] postIds = jdbc.queryForList("SELECT id FROM post WHERE title LIKE ?", String.class, TITLE_PREFIX + "%")
                .toArray();
        if (postIds.length > 0) {
            redis.opsForZSet().remove(PostHotRank.HOT_RANK_KEY, postIds);
            // 发帖会推送到作者粉丝的收件箱（种子用户互相关注），不清理的话开发环境的 Feed 里会堆积已删除的帖子
            Object[] members = Arrays.stream(postIds).map(id -> PostFeed.POST_MEMBER_PREFIX + id).toArray();
            for (String key : redis.keys(PostFeed.FEED_KEY_PREFIX + "*")) {
                redis.opsForZSet().remove(key, members);
            }
        }
        jdbc.update("DELETE FROM post WHERE title LIKE ?", TITLE_PREFIX + "%");
        // 发帖、删帖会改图纸的被引用数并写热门图纸榜（rank:pattern:hot），图纸也要从榜上移除
        Object[] patternIds = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", String.class,
                TITLE_PREFIX + "%").toArray();
        if (patternIds.length > 0) {
            redis.opsForZSet().remove(PATTERN_HOT_RANK_KEY, patternIds);
        }
        jdbc.update("DELETE FROM pattern WHERE title LIKE ?", TITLE_PREFIX + "%");
    }

    // ---------------------------------------------------------------- 发帖成功

    @Test
    void shopVisitWithoutImagesOrPattern() throws Exception {
        String body = create(user1, request(PostType.SHOP_VISIT, "shop", List.of(), null, 1L))
                .andExpect(status().isCreated())
                // MockMvc 不带 context-path；带 /api 的完整地址用 curl 验证过
                .andExpect(header().string(HttpHeaders.LOCATION, matchesPattern(".*/posts/\\d+$")))
                .andExpect(jsonPath("$.type").value("SHOP_VISIT"))
                .andExpect(jsonPath("$.content").value(""))
                .andExpect(jsonPath("$.images").isEmpty())
                .andExpect(jsonPath("$.pattern").isEmpty())
                .andExpect(jsonPath("$.shop.id").value(1))
                .andExpect(jsonPath("$.shop.name").value("豆趣拼豆体验馆（五角场店）"))
                .andExpect(jsonPath("$.shop.area").value("五角场"))
                .andExpect(jsonPath("$.author.id").value(1))
                .andExpect(jsonPath("$.likeCount").value(0))
                .andExpect(jsonPath("$.commentCount").value(0))
                .andExpect(jsonPath("$.liked").value(false))
                .andExpect(jsonPath("$.createTime", endsWith("Z")))
                .andReturn().getResponse().getContentAsString();

        // 库里没有图片时存空字符串
        long id = id(body);
        assertThat(jdbc.queryForObject("SELECT images FROM post WHERE id = ?", String.class, id)).isEmpty();
    }

    @Test
    void showcaseCanReferenceOthersPublishedPattern() throws Exception {
        long others = pattern("others", 2, 1, false);

        String body = create(user1, request(PostType.SHOWCASE, "showcase", List.of(IMG1, IMG2), others, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.images[0]").value(IMG1))
                .andExpect(jsonPath("$.images[1]").value(IMG2))
                .andExpect(jsonPath("$.pattern.id").value(others))
                .andExpect(jsonPath("$.pattern.state").value("VISIBLE"))
                .andExpect(jsonPath("$.pattern.title").value(TITLE_PREFIX + "others"))
                .andExpect(jsonPath("$.shop").isEmpty())
                .andReturn().getResponse().getContentAsString();

        assertThat(refCount(others)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT images FROM post WHERE id = ?", String.class, id(body)))
                .isEqualTo(IMG1 + "," + IMG2);
    }

    @Test
    void patternShareReferencesOwnPublishedPattern() throws Exception {
        long mine = pattern("mine", 1, 1, false);

        create(user1, request(PostType.PATTERN_SHARE, "share", List.of(), mine, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("PATTERN_SHARE"))
                .andExpect(jsonPath("$.pattern.state").value("VISIBLE"));

        assertThat(refCount(mine)).isEqualTo(1);
    }

    @Test
    void titleIsStripped() throws Exception {
        Map<String, Object> body = request(PostType.SHOP_VISIT, "strip", List.of(), null, 1L);
        body.put("title", "  " + TITLE_PREFIX + "strip  ");

        create(user1, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value(TITLE_PREFIX + "strip"));
    }

    // ---------------------------------------------------------------- 引用图纸失败

    @Test
    void patternShareRejectsOthersPattern() throws Exception {
        long others = pattern("others", 2, 1, false);

        create(user1, request(PostType.PATTERN_SHARE, "share", List.of(), others, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POST_PATTERN_INVALID"))
                .andExpect(jsonPath("$.detail").value("只能分享自己已发布的图纸"));

        assertThat(refCount(others)).isZero();
        assertThat(postCount()).isZero();
    }

    @Test
    void referencingUnpublishedDeletedOrUnknownPatternIsRejected() throws Exception {
        long myDraft = pattern("mydraft", 1, 0, false);
        long offShelf = pattern("offshelf", 2, 2, false);
        long deleted = pattern("deleted", 2, 1, true);

        // 作者本人也不能引用自己的草稿：要先发布
        for (long patternId : new long[]{myDraft, offShelf, deleted, 999_999_999L}) {
            create(user1, request(PostType.SHOWCASE, "bad", List.of(IMG1), patternId, null))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("POST_PATTERN_INVALID"))
                    .andExpect(jsonPath("$.detail").value("引用的图纸不存在或未发布"));
        }
        create(user1, request(PostType.PATTERN_SHARE, "bad", List.of(), myDraft, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POST_PATTERN_INVALID"));

        assertThat(refCount(myDraft)).isZero();
        assertThat(refCount(offShelf)).isZero();
        assertThat(refCount(deleted)).isZero();
        assertThat(postCount()).isZero();
    }

    // ---------------------------------------------------------------- 按类型的字段规则

    @Test
    void fieldRulesPerType() throws Exception {
        long mine = pattern("mine", 1, 1, false);

        expectFieldsInvalid(request(PostType.PATTERN_SHARE, "r", List.of(), null, null), "发布图纸必须关联图纸");
        expectFieldsInvalid(request(PostType.PATTERN_SHARE, "r", List.of(), mine, 1L), "发布图纸不能关联店铺");
        expectFieldsInvalid(request(PostType.SHOWCASE, "r", List.of(IMG1), null, 1L), "晒成品不能关联店铺");
        expectFieldsInvalid(request(PostType.SHOWCASE, "r", List.of(), null, null), "晒成品至少需要");
        expectFieldsInvalid(request(PostType.SHOP_VISIT, "r", List.of(), mine, null), "探店打卡必须关联店铺");

        // 字段规则不通过时不会动 ref_count，也不插入帖子
        assertThat(refCount(mine)).isZero();
        assertThat(postCount()).isZero();
    }

    @Test
    void unknownShopIsRejected() throws Exception {
        create(user1, request(PostType.SHOP_VISIT, "shop", List.of(), null, 999_999L))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POST_SHOP_INVALID"));
    }

    @Test
    void shopIsCheckedBeforePatternReference() throws Exception {
        // 店铺不存在时直接失败，不会先给图纸加引用再回滚
        long mine = pattern("mine", 1, 1, false);

        create(user1, request(PostType.SHOP_VISIT, "shop", List.of(), mine, 999_999L))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POST_SHOP_INVALID"));

        assertThat(refCount(mine)).isZero();
    }

    // ---------------------------------------------------------------- 图片

    @Test
    void invalidImageUrlsAreRejected() throws Exception {
        List<String> bad = List.of(
                "https://example.com/a.jpg",                            // 外链
                "/api/uploads/2026/11/a,b.jpg",                         // 逗号会破坏逗号分隔的存储
                "/api/uploads/../../etc/passwd.jpg",                    // 路径穿越
                "/api/uploads/2026/11/3f2a9c1e0b7d4e8a9c6b5d4e3f2a1b0c.gif",   // 不支持的格式
                "/api/uploads/2026/11/3F2A9C1E0B7D4E8A9C6B5D4E3F2A1B0C.jpg");  // 文件名由后端生成，只有小写
        for (String url : bad) {
            create(user1, request(PostType.SHOWCASE, "img", List.of(url), null, null))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("POST_IMAGES_INVALID"));
        }
        assertThat(postCount()).isZero();
    }

    @Test
    void duplicateImagesAreRejected() throws Exception {
        create(user1, request(PostType.SHOWCASE, "img", List.of(IMG1, IMG1), null, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POST_IMAGES_INVALID"))
                .andExpect(jsonPath("$.detail", containsString("重复")));
    }

    // ---------------------------------------------------------------- 注解校验和登录

    @Test
    void annotationValidationErrorsListFields() throws Exception {
        Map<String, Object> body = request(PostType.SHOWCASE, "v", List.of(IMG1), null, null);
        body.put("title", "   ");
        create(user1, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.errors[0].field").value("title"));

        Map<String, Object> tooMany = request(PostType.SHOWCASE, "v", java.util.Collections.nCopies(10, IMG1), null, null);
        create(user1, tooMany)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.errors[0].field").value("images"));

        Map<String, Object> noType = request(PostType.SHOWCASE, "v", List.of(IMG1), null, null);
        noType.remove("type");
        create(user1, noType)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("type"));
    }

    @Test
    void unknownTypeIsBadRequest() throws Exception {
        Map<String, Object> body = request(PostType.SHOWCASE, "v", List.of(IMG1), null, null);
        body.put("type", "DISCUSSION");
        create(user1, body).andExpect(status().isBadRequest());
    }

    @Test
    void anonymousCannotCreate() throws Exception {
        mvc.perform(post("/posts").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(request(PostType.SHOP_VISIT, "anon", List.of(), null, 1L))))
                .andExpect(status().isUnauthorized());
        assertThat(postCount()).isZero();
    }

    // ---------------------------------------------------------------- 详情

    @Test
    void detailIsPublicAndPatternCardFollowsViewer() throws Exception {
        long mine = pattern("mine", 1, 1, false);
        long postId = id(create(user1, request(PostType.PATTERN_SHARE, "share", List.of(), mine, null))
                .andReturn().getResponse().getContentAsString());

        mvc.perform(get("/posts/{id}", postId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(postId))
                .andExpect(jsonPath("$.liked").value(false))
                .andExpect(jsonPath("$.pattern.state").value("VISIBLE"));

        // 作者撤回图纸：作者本人仍能看到卡片，其他人和匿名只看到 HIDDEN（没有标题等字段）
        jdbc.update("UPDATE pattern SET status = 0 WHERE id = ?", mine);
        detail(postId, user1).andExpect(jsonPath("$.pattern.state").value("VISIBLE"));
        detail(postId, user2)
                .andExpect(jsonPath("$.pattern.state").value("HIDDEN"))
                .andExpect(jsonPath("$.pattern.title").doesNotExist());
        mvc.perform(get("/posts/{id}", postId)).andExpect(jsonPath("$.pattern.state").value("HIDDEN"));

        // 图纸删除：所有人都是 DELETED，帖子本身照常显示
        jdbc.update("UPDATE pattern SET deleted = 1 WHERE id = ?", mine);
        detail(postId, user1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pattern.id").value(mine))
                .andExpect(jsonPath("$.pattern.state").value("DELETED"));
    }

    @Test
    void deletedOrUnknownPostIsNotFound() throws Exception {
        long postId = id(create(user1, request(PostType.SHOP_VISIT, "gone", List.of(), null, 1L))
                .andReturn().getResponse().getContentAsString());
        jdbc.update("UPDATE post SET deleted = 1 WHERE id = ?", postId);

        detail(postId, user1)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POST_NOT_FOUND"));
        mvc.perform(get("/posts/{id}", 999_999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POST_NOT_FOUND"));
    }

    @Test
    void danglingPatternReferenceIsServerError() throws Exception {
        // post.pattern_id 指向从来不存在的图纸：数据坏了，返回 500，而不是 pattern: null 假装没有关联
        jdbc.update("INSERT INTO post (user_id, type, pattern_id, title) VALUES (1, 2, 999999999, ?)", TITLE_PREFIX + "dangling");
        long postId = jdbc.queryForObject("SELECT id FROM post WHERE title = ?", Long.class, TITLE_PREFIX + "dangling");

        mvc.perform(get("/posts/{id}", postId)).andExpect(status().isInternalServerError());
    }

    // ---------------------------------------------------------------- 工具方法

    private void expectFieldsInvalid(Map<String, Object> body, String detail) throws Exception {
        create(user1, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POST_FIELDS_INVALID"))
                .andExpect(jsonPath("$.detail", containsString(detail)));
    }

    static Map<String, Object> request(PostType type, String name, List<String> images, Long patternId, Long shopId) {
        Map<String, Object> body = new HashMap<>();
        body.put("type", type.name());
        body.put("title", TITLE_PREFIX + name);
        body.put("images", images);
        body.put("patternId", patternId);
        body.put("shopId", shopId);
        return body;
    }

    private ResultActions create(String token, Map<String, Object> body) throws Exception {
        MockHttpServletRequestBuilder req = post("/posts")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body));
        return mvc.perform(auth(req, token));
    }

    private ResultActions detail(long postId, String token) throws Exception {
        return mvc.perform(auth(get("/posts/{id}", postId), token));
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder req, String token) {
        return req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private static long id(String body) {
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    /** 本测试建的帖子数（库里还有种子帖子）。 */
    private int postCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM post WHERE title LIKE ?", Integer.class, TITLE_PREFIX + "%");
    }

    private int refCount(long patternId) {
        return refCount(jdbc, patternId);
    }

    static int refCount(JdbcTemplate jdbc, long patternId) {
        return jdbc.queryForObject("SELECT ref_count FROM pattern WHERE id = ?", Integer.class, patternId);
    }

    private long pattern(String name, long userId, int status, boolean isDeleted) {
        return pattern(jdbc, name, userId, status, isDeleted);
    }

    /** 1×1 的图纸，只有 pattern 行；用 KeyHolder 取自增 id（连接池里的连接不固定，不能用 LAST_INSERT_ID()）。 */
    static long pattern(JdbcTemplate jdbc, String name, long userId, int status, boolean isDeleted) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO pattern (user_id, title, width, height, brand, bead_count, color_count, status, deleted) "
                            + "VALUES (?, ?, 1, 1, 'MARD', 1, 1, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, TITLE_PREFIX + name);
            ps.setInt(3, status);
            ps.setInt(4, isDeleted ? 1 : 0);
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
