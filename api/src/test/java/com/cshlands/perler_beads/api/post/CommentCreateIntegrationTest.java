package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * POST /posts/{id}/comments。
 * <p>
 * 帖子直接用 SQL 插入，作者是种子用户 1，评论者是用户 2。标题前缀和清理方法同 {@link PostCreateIntegrationTest}，
 * 评论在删帖子之前按帖子 id 删除。CommentMapper 用 spy：默认走真实逻辑，只有回滚的用例让它抛异常。
 */
@SpringBootTest
@AutoConfigureMockMvc
class CommentCreateIntegrationTest {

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

    @MockitoSpyBean
    private CommentMapper commentMapper;

    private final List<Long> postIds = new ArrayList<>();
    private String author;
    private String commenter;

    @BeforeEach
    void login() {
        author = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        commenter = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        postIds.forEach(id -> jdbc.update("DELETE FROM comment WHERE post_id = ?", id));
        PostCreateIntegrationTest.cleanUp(jdbc, redis);
        sessions.remove(author);
        sessions.remove(commenter);
    }

    // ---------------------------------------------------------------- 成功

    @Test
    void createsCommentAndReturnsIt() throws Exception {
        long postId = newPost();

        String body = comment(commenter, postId, "  配色好看！\n求图纸  ")
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION))   // 没有查单条评论的接口
                .andExpect(jsonPath("$.content").value("配色好看！\n求图纸"))   // 只去首尾空白
                .andExpect(jsonPath("$.author.id").value(2))
                .andExpect(jsonPath("$.author.nickName").value("像素画师"))
                .andExpect(jsonPath("$.createTime", endsWith("Z")))
                .andReturn().getResponse().getContentAsString();

        // 返回的就是刚插入的那一条
        long id = ((Number) JsonPath.read(body, "$.id")).longValue();
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM comment WHERE id = ?", id);
        assertThat(((Number) row.get("post_id")).longValue()).isEqualTo(postId);
        assertThat(((Number) row.get("user_id")).longValue()).isEqualTo(2);
        assertThat(((Number) row.get("parent_id")).longValue()).isZero();
        assertThat(((Number) row.get("deleted")).intValue()).isZero();
        assertThat(row.get("content")).isEqualTo("配色好看！\n求图纸");
        mvc.perform(get("/posts/{id}", postId)).andExpect(jsonPath("$.commentCount").value(1));
    }

    @Test
    void sameUserCanCommentRepeatedlyIncludingAuthor() throws Exception {
        long postId = newPost();

        comment(author, postId, "自己顶一下").andExpect(status().isCreated());
        comment(author, postId, "自己顶一下").andExpect(status().isCreated());

        assertThat(commentCount(postId)).isEqualTo(2);
        assertThat(commentRows(postId)).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"100", "600"})
    void numericContentIsTreatedAsText(String content) throws Exception {
        comment(commenter, newPost(), content)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.content").value(content));
    }

    @Test
    void contentOf512CharactersIsAccepted() throws Exception {
        // 首尾空白不计入长度
        comment(commenter, newPost(), " " + "字".repeat(512) + " ").andExpect(status().isCreated());
    }

    // ---------------------------------------------------------------- 失败

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\n\t"})
    void blankContentIsRejected(String content) throws Exception {
        long postId = newPost();

        comment(commenter, postId, content)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("content"));

        assertThat(commentCount(postId)).isZero();
        assertThat(commentRows(postId)).isZero();
    }

    @Test
    void tooLongContentIsRejected() throws Exception {
        long postId = newPost();

        comment(commenter, postId, "字".repeat(513))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("content"));

        assertThat(commentCount(postId)).isZero();
    }

    @Test
    void missingOrDeletedPostIsNotFoundWithoutInserting() throws Exception {
        long deleted = newPost();
        jdbc.update("UPDATE post SET deleted = 1 WHERE id = ?", deleted);

        for (long id : List.of(deleted, 999_999_999L)) {
            comment(commenter, id, "好看")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("POST_NOT_FOUND"));
            assertThat(commentRows(id)).isZero();
        }
        assertThat(commentCount(deleted)).isZero();
        verify(commentMapper, never()).insertComment(any());   // 先更新计数，没有走到插入
    }

    @Test
    void requiresLogin() throws Exception {
        long postId = newPost();

        mvc.perform(post("/posts/{id}/comments", postId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\": \"好看\"}"))
                .andExpect(status().isUnauthorized());

        assertThat(commentRows(postId)).isZero();
    }

    @Test
    void countRollsBackWhenInsertFails() throws Exception {
        long postId = newPost();
        doThrow(new DataIntegrityViolationException("模拟插入评论失败")).when(commentMapper).insertComment(any());

        comment(commenter, postId, "好看").andExpect(status().isInternalServerError());

        assertThat(commentCount(postId)).isZero();
        assertThat(commentRows(postId)).isZero();
    }

    // ---------------------------------------------------------------- 并发

    @Test
    void concurrentCommentsAreAllCounted() throws Exception {
        long postId = newPost();

        List<Integer> statuses = concurrently(8, i -> comment(commenter, postId, "并发 " + i));

        assertThat(statuses).containsOnly(201);
        assertThat(commentCount(postId)).isEqualTo(8);
        assertThat(commentRows(postId)).isEqualTo(8);
    }

    @Test
    void commentsRacingWithDeleteStayConsistent() throws Exception {
        long postId = newPost();

        // 第 4 个请求是删帖，其余是评论：每条评论要么在删帖之前成功，要么 404，没有 500。各有几条看谁先拿到锁
        List<Integer> statuses = concurrently(8, i -> i == 3
                ? mvc.perform(auth(delete("/posts/{id}", postId), author))
                : comment(commenter, postId, "并发 " + i));

        assertThat(statuses.get(3)).isEqualTo(204);
        assertThat(statuses).isSubsetOf(201, 204, 404);
        int created = Collections.frequency(statuses, 201);
        assertThat(commentCount(postId)).isEqualTo(created);
        assertThat(commentRows(postId)).isEqualTo(created);
    }

    // ---------------------------------------------------------------- 工具方法

    private ResultActions comment(String token, long postId, String content) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("content", content);
        return mvc.perform(auth(post("/posts/{id}/comments", postId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)), token));
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String token) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private interface Task {
        ResultActions run(int index) throws Exception;
    }

    /** 同时发出 n 个请求，按序号返回状态码。 */
    private static List<Integer> concurrently(int n, Task task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.run(index).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    /** 帖子上的冗余计数。 */
    private int commentCount(long postId) {
        return jdbc.queryForObject("SELECT comments FROM post WHERE id = ?", Integer.class, postId);
    }

    /** 实际的评论行数。 */
    private int commentRows(long postId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM comment WHERE post_id = ?", Integer.class, postId);
    }

    /** 用户 1 的晒成品帖。 */
    private long newPost() {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> con.prepareStatement(
                "INSERT INTO post (user_id, type, title) VALUES (1, 2, '"
                        + PostCreateIntegrationTest.TITLE_PREFIX + "comment')",
                Statement.RETURN_GENERATED_KEYS), keys);
        long id = Objects.requireNonNull(keys.getKey()).longValue();
        postIds.add(id);
        return id;
    }
}
