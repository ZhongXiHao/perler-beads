package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

/**
 * DELETE /comments/{id}。
 * <p>
 * 帖子和评论都直接用 SQL 插入：帖子作者是种子用户 1，评论作者是用户 2，其他人是用户 3。每个帖子的计数从 5 开始。
 * 标题前缀和清理方法同 {@link PostCreateIntegrationTest}，评论在删帖子之前按帖子 id 删除。
 * 两个 Mapper 用 spy：默认走真实逻辑，只有个别用例打桩。
 */
@SpringBootTest
@AutoConfigureMockMvc
class CommentDeleteIntegrationTest {

    private static final int INITIAL_COUNT = 5;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;

    @MockitoSpyBean
    private PostMapper postMapper;
    @MockitoSpyBean
    private CommentMapper commentMapper;

    private final List<Long> postIds = new ArrayList<>();
    private String postAuthor;
    private String commenter;
    private String other;

    @BeforeEach
    void login() {
        postAuthor = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        commenter = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));
        other = sessions.create(new LoginUser(3, "其他人", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        postIds.forEach(id -> jdbc.update("DELETE FROM comment WHERE post_id = ?", id));
        PostCreateIntegrationTest.cleanUp(jdbc, redis);
        sessions.remove(postAuthor);
        sessions.remove(commenter);
        sessions.remove(other);
    }

    // ---------------------------------------------------------------- 权限

    @Test
    void commenterCanDelete() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 2);
        long untouched = newComment(postId, 2);

        deleteComment(commenter, id).andExpect(status().isNoContent());

        assertDeleted(postId, id);
        assertThat(deletedFlag(untouched)).isZero();   // 只删这一条
        mvc.perform(get("/posts/{id}/comments", postId))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(untouched));
    }

    @Test
    void postAuthorCanDeleteOthersComment() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 2);

        deleteComment(postAuthor, id).andExpect(status().isNoContent());

        assertDeleted(postId, id);
    }

    @Test
    void postAuthorCanDeleteOwnComment() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 1);

        deleteComment(postAuthor, id).andExpect(status().isNoContent());

        assertDeleted(postId, id);
    }

    @Test
    void othersAreForbiddenAndAnonymousIsUnauthorized() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 2);

        deleteComment(other, id)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("COMMENT_FORBIDDEN"));
        mvc.perform(delete("/comments/{id}", id)).andExpect(status().isUnauthorized());

        assertUntouched(postId, id);
    }

    @Test
    void postAuthorOfAnotherPostIsForbidden() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 2);
        long othersPost = newPost();
        jdbc.update("UPDATE post SET user_id = 3 WHERE id = ?", othersPost);   // 用户 3 有自己的帖子，但不是这一个

        deleteComment(other, id).andExpect(status().isForbidden());

        assertUntouched(postId, id);
    }

    // ---------------------------------------------------------------- 404

    @Test
    void repeatedDeleteIsNotFoundAndDecrementsOnlyOnce() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 2);
        deleteComment(commenter, id).andExpect(status().isNoContent());

        expectNotFound(deleteComment(commenter, id));
        expectNotFound(deleteComment(other, id));   // 已删除的对没有权限的人也是 404，不是 403

        assertDeleted(postId, id);
    }

    @Test
    void commentOfDeletedPostIsNotFound() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 2);
        jdbc.update("UPDATE post SET deleted = 1 WHERE id = ?", postId);

        expectNotFound(deleteComment(commenter, id));
        expectNotFound(deleteComment(postAuthor, id));
        expectNotFound(deleteComment(other, id));

        assertUntouched(postId, id);
    }

    @Test
    void unknownCommentOrPostIsNotFound() throws Exception {
        expectNotFound(deleteComment(commenter, 999_999_999L));

        long orphanPostId = 999_999_998L;
        postIds.add(orphanPostId);
        expectNotFound(deleteComment(commenter, newComment(orphanPostId, 2)));
    }

    // ---------------------------------------------------------------- 计数、事务、并发

    @Test
    void countAlreadyZeroDoesNotBlockDelete() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 2);
        jdbc.update("UPDATE post SET comments = 0 WHERE id = ?", postId);

        deleteComment(commenter, id).andExpect(status().isNoContent());

        assertThat(deletedFlag(id)).isEqualTo(1);
        assertThat(commentCount(postId)).isZero();
    }

    @Test
    void deleteRollsBackWhenDecrementFails() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 2);
        doThrow(new IllegalStateException("模拟减计数失败")).when(postMapper).decrementCommentCount(anyLong());

        deleteComment(commenter, id).andExpect(status().isInternalServerError());

        assertUntouched(postId, id);
    }

    @Test
    void deletedBetweenCheckAndUpdateIsNotFound() throws Exception {
        long postId = newPost();
        long id = newComment(postId, 2);
        CommentRow beforeDelete = commentMapper.selectById(id);
        jdbc.update("UPDATE comment SET deleted = 1 WHERE id = ?", id);
        doReturn(beforeDelete).when(commentMapper).selectById(id);   // 检查时还没删除

        expectNotFound(deleteComment(commenter, id));

        assertThat(commentCount(postId)).isEqualTo(INITIAL_COUNT);   // 影响 0 行，不减计数
    }

    @Test
    void concurrentDeletesDecrementOnlyOnce() throws Exception {
        int threads = 8;
        long postId = newPost();
        long id = newComment(postId, 2);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String token = i % 2 == 0 ? commenter : postAuthor;   // 评论作者和帖子作者同时删
                futures.add(pool.submit(() -> {
                    start.await();
                    return deleteComment(token, id).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(Collections.frequency(statuses, 204)).isEqualTo(1);
        assertThat(Collections.frequency(statuses, 404)).isEqualTo(threads - 1);
        assertDeleted(postId, id);
    }

    // ---------------------------------------------------------------- 工具方法

    private ResultActions deleteComment(String token, long id) throws Exception {
        return mvc.perform(delete("/comments/{id}", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private static void expectNotFound(ResultActions result) throws Exception {
        result.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("COMMENT_NOT_FOUND"));
    }

    /** 评论被软删除，计数恰好减 1。 */
    private void assertDeleted(long postId, long commentId) {
        assertThat(deletedFlag(commentId)).isEqualTo(1);
        assertThat(commentCount(postId)).isEqualTo(INITIAL_COUNT - 1);
    }

    private void assertUntouched(long postId, long commentId) {
        assertThat(deletedFlag(commentId)).isZero();
        assertThat(commentCount(postId)).isEqualTo(INITIAL_COUNT);
    }

    private int deletedFlag(long commentId) {
        return jdbc.queryForObject("SELECT deleted FROM comment WHERE id = ?", Integer.class, commentId);
    }

    private int commentCount(long postId) {
        return jdbc.queryForObject("SELECT comments FROM post WHERE id = ?", Integer.class, postId);
    }

    /** 用户 1 的帖子。 */
    private long newPost() {
        long id = insert("INSERT INTO post (user_id, type, title, comments) VALUES (1, 2, ?, ?)",
                PostCreateIntegrationTest.TITLE_PREFIX + "comment-delete", INITIAL_COUNT);
        postIds.add(id);
        return id;
    }

    private long newComment(long postId, long userId) {
        return insert("INSERT INTO comment (post_id, user_id, content) VALUES (?, ?, '评论内容')", postId, userId);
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
