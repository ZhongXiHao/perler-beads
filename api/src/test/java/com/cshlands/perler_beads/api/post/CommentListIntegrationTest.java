package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.user.UserService;
import com.jayway.jsonpath.JsonPath;

/**
 * GET /posts/{id}/comments，全部匿名访问。
 * <p>
 * 帖子和评论都直接用 SQL 插入，评论时间由测试指定。标题前缀和清理方法同 {@link PostCreateIntegrationTest}，
 * 评论在删帖子之前按帖子 id 删除。UserService 用 spy：走真实逻辑，只用来数调用次数。
 */
@SpringBootTest
@AutoConfigureMockMvc
class CommentListIntegrationTest {

    private static final String T1 = "2026-11-01 10:00:00";
    private static final String T2 = "2026-11-02 10:00:00";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;

    @MockitoSpyBean
    private UserService userService;

    private final List<Long> postIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        postIds.forEach(id -> jdbc.update("DELETE FROM comment WHERE post_id = ?", id));
        PostCreateIntegrationTest.cleanUp(jdbc, redis);
    }

    @Test
    void listsFirstLevelUndeletedCommentsOldestFirst() throws Exception {
        long postId = newPost();
        long later = newComment(postId, 2, T2);
        long first = newComment(postId, 1, T1);   // 时间早但 id 大：按时间排，不按 id
        long second = newComment(postId, 3, T1);  // 时间相同：按 id 排
        long deleted = newComment(postId, 1, T1);
        long reply = newComment(postId, 1, T1);
        newComment(newPost(), 1, T1);             // 别的帖子的评论
        jdbc.update("UPDATE comment SET deleted = 1 WHERE id = ?", deleted);
        jdbc.update("UPDATE comment SET parent_id = ? WHERE id = ?", first, reply);

        String body = getJson(get("/posts/{id}/comments", postId));

        assertThat(ids(body)).containsExactly(first, second, later);
        assertThat(total(body)).isEqualTo(3);
    }

    @Test
    void itemsHaveContentAuthorAndTime() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 2, T1);

        mvc.perform(get("/posts/{id}/comments", postId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].content").value("评论内容"))
                .andExpect(jsonPath("$.items[0].author.id").value(2))
                .andExpect(jsonPath("$.items[0].author.nickName").value("像素画师"))
                .andExpect(jsonPath("$.items[0].createTime", endsWith("Z")))
                // 只有这四个字段，不暴露 postId、deleted
                .andExpect(jsonPath("$.items[0].length()").value(4));
    }

    @Test
    void paginatesWithoutGapsOrDuplicates() throws Exception {
        long postId = newPost();
        List<Long> all = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            all.add(newComment(postId, 1, T1));
        }

        String page1 = getJson(get("/posts/{id}/comments", postId).param("page", "1").param("size", "2"));
        String page2 = getJson(get("/posts/{id}/comments", postId).param("page", "2").param("size", "2"));
        String page3 = getJson(get("/posts/{id}/comments", postId).param("page", "3").param("size", "2"));
        String page4 = getJson(get("/posts/{id}/comments", postId).param("page", "4").param("size", "2"));

        assertThat(ids(page1)).isEqualTo(all.subList(0, 2));
        assertThat(ids(page2)).isEqualTo(all.subList(2, 4));
        assertThat(ids(page3)).isEqualTo(all.subList(4, 5));
        assertThat(ids(page4)).isEmpty();
        for (String page : List.of(page1, page2, page3, page4)) {
            assertThat(total(page)).isEqualTo(5);
        }
    }

    @Test
    void authorsAreLoadedInOneBatch() throws Exception {
        long postId = newPost();
        newComment(postId, 1, T1);
        newComment(postId, 2, T1);
        newComment(postId, 1, T1);

        assertThat(ids(getJson(get("/posts/{id}/comments", postId)))).hasSize(3);

        verify(userService, times(1)).getBriefByIds(any());
    }

    @Test
    void postWithoutCommentsIsEmptyList() throws Exception {
        String body = getJson(get("/posts/{id}/comments", newPost()));

        assertThat(ids(body)).isEmpty();
        assertThat(total(body)).isZero();
    }

    @Test
    void missingOrDeletedPostIsNotFound() throws Exception {
        long deleted = newPost();
        newComment(deleted, 1, T1);
        jdbc.update("UPDATE post SET deleted = 1 WHERE id = ?", deleted);

        for (long id : List.of(deleted, 999_999_999L)) {
            mvc.perform(get("/posts/{id}/comments", id))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("POST_NOT_FOUND"));
        }
    }

    @Test
    void missingAuthorIsInternalServerError() throws Exception {
        long postId = newPost();
        newComment(postId, 999_999_999L, T1);

        mvc.perform(get("/posts/{id}/comments", postId)).andExpect(status().isInternalServerError());
    }

    // ---------------------------------------------------------------- 工具方法

    private String getJson(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private static List<Long> ids(String body) {
        List<Number> ids = JsonPath.read(body, "$.items[*].id");
        return ids.stream().map(Number::longValue).toList();
    }

    private static long total(String body) {
        return ((Number) JsonPath.read(body, "$.total")).longValue();
    }

    private long newPost() {
        long id = insert("INSERT INTO post (user_id, type, title) VALUES (1, 2, ?)",
                PostCreateIntegrationTest.TITLE_PREFIX + "comment-list");
        postIds.add(id);
        return id;
    }

    private long newComment(long postId, long userId, String createTime) {
        return insert("INSERT INTO comment (post_id, user_id, content, create_time) VALUES (?, ?, '评论内容', ?)",
                postId, userId, createTime);
    }

    private long insert(String sql, Object... args) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
