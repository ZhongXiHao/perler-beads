package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

/**
 * 热门分数的维护（发帖、删帖、点赞、评论）和 GET /posts/hot。
 * <p>
 * 用的是真实的 rank:post:hot，库里可能已有别的帖子：本测试只断言自己的帖子，清理时只移除自己的成员。
 * 列表的用例把帖子的发帖时间设成 2099 年，分数一定排在已有帖子前面。
 * 帖子作者是种子用户 1，用户 2、3 点赞和评论。CommentMapper 用 spy，只有失败的用例打桩。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostHotRankIntegrationTest {

    private static final String KEY = PostHotRank.HOT_RANK_KEY;
    private static final String FUTURE = "2099-01-01 00:00:00";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private PostHotRank postHotRank;

    @MockitoSpyBean
    private CommentMapper commentMapper;

    private final List<Long> postIds = new ArrayList<>();
    private final List<String> fakeMembers = new ArrayList<>();
    private String author;
    private String user2;
    private String user3;

    @BeforeEach
    void login() {
        author = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        user2 = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));
        user3 = sessions.create(new LoginUser(3, "豆豆收藏家", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        for (long id : postIds) {
            jdbc.update("DELETE FROM comment WHERE post_id = ?", id);
            redis.delete(PostService.LIKED_KEY_PREFIX + id);
        }
        if (!fakeMembers.isEmpty()) {
            redis.opsForZSet().remove(KEY, fakeMembers.toArray());
        }
        PostCreateIntegrationTest.cleanUp(jdbc, redis);
        sessions.remove(author);
        sessions.remove(user2);
        sessions.remove(user3);
    }

    // ---------------------------------------------------------------- 分数

    @Test
    void newPostEntersRankWithHeatZero() throws Exception {
        String body = mvc.perform(auth(post("/posts"), author)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\": \"SHOWCASE\", \"title\": \"" + PostCreateIntegrationTest.TITLE_PREFIX
                                + "hot\", \"images\": [\"" + PostCreateIntegrationTest.IMG1 + "\"]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(body, "$.id")).longValue();

        assertThat(heat(id)).isCloseTo(0, within(1e-6));   // log10(0 + 1) = 0，分数只有时间项
    }

    @Test
    void likesChangeHeat() throws Exception {
        long id = newPost(FUTURE);

        perform(put("/posts/{id}/like", id), user2);
        assertThat(heat(id)).isCloseTo(1, within(1e-6));   // 第一个赞就让分数变高
        perform(put("/posts/{id}/like", id), user3);
        assertThat(heat(id)).isCloseTo(2, within(1e-6));
        perform(delete("/posts/{id}/like", id), user3);
        assertThat(heat(id)).isCloseTo(1, within(1e-6));
    }

    @Test
    void commentsCountDistinctCommentersExcludingPostAuthor() throws Exception {
        long id = newPost(FUTURE);

        comment(user2, id);
        assertThat(heat(id)).isCloseTo(2, within(1e-6));
        comment(user2, id);     // 同一个人再评论，人数不变
        comment(author, id);    // 帖子作者不算
        assertThat(heat(id)).isCloseTo(2, within(1e-6));
        comment(user3, id);
        assertThat(heat(id)).isCloseTo(4, within(1e-6));
        perform(put("/posts/{id}/like", id), user2);
        assertThat(heat(id)).isCloseTo(5, within(1e-6));   // 1 个赞 + 2 × 2 人

        long user3Comment = jdbc.queryForObject("SELECT id FROM comment WHERE post_id = ? AND user_id = 3",
                Long.class, id);
        perform(delete("/comments/{id}", user3Comment), user3).andExpect(status().isNoContent());
        assertThat(heat(id)).isCloseTo(3, within(1e-6));
    }

    @Test
    void deletedPostLeavesRankAndIsNotAddedBack() throws Exception {
        long id = newPost(FUTURE);
        comment(user2, id);
        assertThat(score(id)).isNotNull();

        perform(delete("/posts/{id}", id), author).andExpect(status().isNoContent());
        assertThat(score(id)).isNull();

        // 删帖之后才到的重新算分（并发时可能发生）不会把它加回去，不存在的帖子也不会
        postHotRank.addOrUpdatePostScore(id);
        postHotRank.addOrUpdatePostScore(999_999_999L);
        assertThat(score(id)).isNull();
        assertThat(redis.opsForZSet().score(KEY, "999999999")).isNull();
    }

    @Test
    void rankIsNotUpdatedWhenTransactionRollsBack() throws Exception {
        long id = newPost(FUTURE);
        // 让写榜单那一行之后的一步失败：失败在它之前的话，改成在事务里直接写榜单也测不出来
        doThrow(new DataIntegrityViolationException("模拟查询评论失败")).when(commentMapper).selectById(anyLong());

        perform(post("/posts/{id}/comments", id)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\": \"好看\"}"), user2)
                .andExpect(status().isInternalServerError());

        assertThat(score(id)).isNull();   // 事务回滚，afterCommit 不执行
    }

    @Test
    void scoringFailureDoesNotAffectLikeOrComment() throws Exception {
        long id = newPost(FUTURE);
        doThrow(new IllegalStateException("模拟算分失败")).when(commentMapper).countCommenters(anyLong(), anyLong());

        perform(put("/posts/{id}/like", id), user2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.likeCount").value(1));
        perform(post("/posts/{id}/comments", id)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\": \"好看\"}"), user2)
                .andExpect(status().isCreated());

        assertThat(score(id)).isNull();
    }

    @Test
    void rankKeepsOnlyTopEntries() {
        long id = newPost(FUTURE);
        // 补上分数很低的假成员，让榜单超过上限；真实帖子的分数都是正数，不会被裁掉
        long existing = Objects.requireNonNull(redis.opsForZSet().zCard(KEY));
        for (long i = 0; i < PostHotRank.MAX_SIZE - existing + 5; i++) {
            String member = "fake-" + i;
            fakeMembers.add(member);
            redis.opsForZSet().add(KEY, member, -1_000_000 + i);
        }

        postHotRank.addOrUpdatePostScore(id);

        assertThat(redis.opsForZSet().zCard(KEY)).isEqualTo(PostHotRank.MAX_SIZE);
        assertThat(score(id)).isNotNull();
        assertThat(redis.opsForZSet().score(KEY, "fake-0")).isNull();   // 分数最低的被裁掉
    }

    // ---------------------------------------------------------------- GET /posts/hot

    @Test
    void listsByScoreWithPagination() throws Exception {
        long cold = newPost(FUTURE);
        long warm = newPost(FUTURE);
        long hot = newPost(FUTURE);
        perform(put("/posts/{id}/like", warm), user2);
        comment(user2, hot);
        comment(user3, hot);
        postHotRank.addOrUpdatePostScore(cold);

        String all = getJson(get("/posts/hot"), null);
        String page1 = getJson(get("/posts/hot").param("page", "1").param("size", "2"), null);
        String page2 = getJson(get("/posts/hot").param("page", "2").param("size", "2"), null);

        assertThat(ids(all)).startsWith(hot, warm, cold);
        assertThat(ids(page1)).containsExactly(hot, warm);
        assertThat(ids(page2)).startsWith(cold);
        long count = Objects.requireNonNull(redis.opsForZSet().zCard(KEY));
        assertThat(total(all)).isEqualTo(total(page2)).isEqualTo(count);
        // 每一项和帖子详情字段相同
        assertThat((Integer) JsonPath.read(all, "$.items[0].commentCount")).isEqualTo(2);
        assertThat((String) JsonPath.read(all, "$.items[0].author.nickName")).isEqualTo("拼豆小白");
    }

    @Test
    void likedFollowsViewer() throws Exception {
        long id = newPost(FUTURE);
        perform(put("/posts/{id}/like", id), user2);

        assertThat((Boolean) JsonPath.read(getJson(get("/posts/hot"), user2), "$.items[0].liked")).isTrue();
        assertThat((Boolean) JsonPath.read(getJson(get("/posts/hot"), user3), "$.items[0].liked")).isFalse();
        assertThat((Boolean) JsonPath.read(getJson(get("/posts/hot"), null), "$.items[0].liked")).isFalse();
    }

    @Test
    void deletedPostLeftInRankIsSkipped() throws Exception {
        long kept = newPost(FUTURE);
        long removed = newPost(FUTURE);
        postHotRank.addOrUpdatePostScore(kept);
        postHotRank.addOrUpdatePostScore(removed);
        // 算分和删帖并发时，榜单里可能残留已删除的帖子
        jdbc.update("UPDATE post SET deleted = 1 WHERE id = ?", removed);

        assertThat(ids(getJson(get("/posts/hot"), null))).contains(kept).doesNotContain(removed);
    }

    @Test
    void pageBeyondRankIsEmptyWithTotal() throws Exception {
        postHotRank.addOrUpdatePostScore(newPost(FUTURE));
        long count = Objects.requireNonNull(redis.opsForZSet().zCard(KEY));

        for (String page : List.of("100", "85899345", "2147483647")) {
            String body = getJson(get("/posts/hot").param("page", page).param("size", "50"), null);
            assertThat(ids(body)).isEmpty();
            assertThat(total(body)).isEqualTo(count);
        }
    }

    @Test
    void hotPathIsNotTakenAsPostId() throws Exception {
        mvc.perform(get("/posts/hot")).andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray());
    }

    // ---------------------------------------------------------------- 工具方法

    private ResultActions perform(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mvc.perform(auth(request, token));
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String token) {
        return token == null ? request : request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private void comment(String token, long postId) throws Exception {
        perform(post("/posts/{id}/comments", postId)
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\": \"好看\"}"), token)
                .andExpect(status().isCreated());
    }

    private String getJson(MockHttpServletRequestBuilder request, String token) throws Exception {
        return perform(request, token).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private static List<Long> ids(String body) {
        List<Number> ids = JsonPath.read(body, "$.items[*].id");
        return ids.stream().map(Number::longValue).toList();
    }

    private static long total(String body) {
        return ((Number) JsonPath.read(body, "$.total")).longValue();
    }

    private Double score(long postId) {
        return redis.opsForZSet().score(KEY, String.valueOf(postId));
    }

    /** 从分数里减掉时间项，还原出热度：分数 = log10(热度 + 1) + 时间项。 */
    private double heat(long postId) {
        Double score = score(postId);
        assertThat(score).as("帖子 %d 不在榜单里", postId).isNotNull();
        Timestamp createTime = jdbc.queryForObject("SELECT create_time FROM post WHERE id = ?", Timestamp.class, postId);
        return Math.pow(10, score - createTime.toInstant().getEpochSecond() / 45000.0) - 1;
    }

    /** 用户 1 的晒成品帖，直接插入，不经过发帖接口，所以一开始不在榜单里。 */
    private long newPost(String createTime) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO post (user_id, type, title, create_time) VALUES (1, 2, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, PostCreateIntegrationTest.TITLE_PREFIX + "hot");
            ps.setString(2, createTime);
            return ps;
        }, keys);
        long id = Objects.requireNonNull(keys.getKey()).longValue();
        postIds.add(id);
        return id;
    }
}
