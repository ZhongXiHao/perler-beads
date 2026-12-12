package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;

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

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * GET /posts/feed。
 * <p>
 * 读者是一个不存在的用户 {@link #READER}，关注了种子用户 1、2（follow 表没有外键），收件箱完全由测试控制。
 * 帖子直接插库、score 直接写 Redis，这样能造出「同一秒有很多帖子」的情况。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostFeedReadIntegrationTest {

    private static final long READER = 999_999_998L;
    private static final String FEED = PostFeed.FEED_KEY_PREFIX + READER;
    private static final long T = 1_765_180_800_000L;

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

    private String reader;
    private String user1;

    @BeforeEach
    void setUp() {
        reader = sessions.create(new LoginUser(READER, "reader", "", LoginUser.ROLE_USER));
        user1 = sessions.create(new LoginUser(1, "u1", "", LoginUser.ROLE_USER));
        redis.delete(FEED);
        jdbc.update("INSERT INTO follow (user_id, follow_user_id) VALUES (?, 1), (?, 2)", READER, READER);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM follow WHERE user_id = ?", READER);
        PostCreateIntegrationTest.cleanUp(jdbc, redis);
        redis.delete(FEED);
        sessions.remove(reader);
        sessions.remove(user1);
    }

    @Test
    void publishedPostShowsUpInFansFeed() throws Exception {
        // 走真实的发帖接口：推送和读取的 key、member、score 格式要对得上
        String created = mvc.perform(post("/posts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(PostCreateIntegrationTest.request(PostType.SHOWCASE, "feed",
                                List.of(PostCreateIntegrationTest.IMG1), null, null))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();

        Page page = read(null, 0, 20);

        assertThat(page.ids()).containsExactly(((Number) JsonPath.read(created, "$.id")).longValue());
        assertThat(JsonPath.<Integer>read(page.body(), "$.items[0].author.id")).isEqualTo(1);
        assertThat(JsonPath.<Boolean>read(page.body(), "$.items[0].liked")).isFalse();
        assertThat(page.offset()).isEqualTo(1);
        assertThat(read(page.minTime(), page.offset(), 20)).matches(p -> p.ids().isEmpty() && p.minTime() == 0);
    }

    @Test
    void newestFirstAcrossAuthors() throws Exception {
        long oldest = inbox(1, T);
        long newest = inbox(1, T + 2000);
        long middle = inbox(2, T + 1000);   // id 最大但时间在中间：按收件箱排，不按 id

        assertThat(read(null, 0, 20).ids()).containsExactly(newest, middle, oldest);
        assertThat(readAll(1)).containsExactly(newest, middle, oldest);
    }

    @Test
    void samePagesWithinOneSecondNeitherRepeatNorLoop() throws Exception {
        List<Long> all = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            all.add(inbox(1, T));
        }
        all.add(inbox(1, T - 1000));

        // offset 不累加的话，第三页会和第二页一样，一直循环
        assertThat(readAll(2)).containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    void filteredPostsKeepTheirPlaceSoNextPageSkipsNothing() throws Exception {
        List<Long> sameSecond = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            sameSecond.add(inbox(1, T));
        }
        long first = read(null, 0, 1).ids().getFirst();
        jdbc.update("UPDATE post SET deleted = 1 WHERE id = ?", first);
        sameSecond.remove(first);

        // 读的时候把已删除的从收件箱移除的话，后面的往前移一位，第二页会漏掉一条
        assertThat(readAll(2)).containsExactlyInAnyOrderElementsOf(sameSecond);
        assertThat(redis.opsForZSet().zCard(FEED)).isEqualTo(4);   // 读取不改收件箱
    }

    @Test
    void unfollowedAuthorsAreHiddenUntilFollowedAgain() throws Exception {
        long fromUser2 = inbox(2, T + 1000);
        long fromUser1 = inbox(1, T);
        jdbc.update("DELETE FROM follow WHERE user_id = ? AND follow_user_id = 2", READER);

        // 第一页全被过滤：items 为空，但 minTime 不是 0，后面还有
        Page first = read(null, 0, 1);
        assertThat(first.ids()).isEmpty();
        assertThat(first.minTime()).isEqualTo(T + 1000);
        assertThat(readAll(1)).containsExactly(fromUser1);

        jdbc.update("INSERT INTO follow (user_id, follow_user_id) VALUES (?, 2)", READER);
        assertThat(readAll(1)).containsExactly(fromUser2, fromUser1);
    }

    @Test
    void otherMemberTypesAreSkippedButStillPaged() throws Exception {
        redis.opsForZSet().add(FEED, "pattern:1", T + 1000);
        long postId = inbox(1, T);

        Page first = read(null, 0, 1);   // 整页都不是帖子，不能当成没有更多
        assertThat(first.ids()).isEmpty();
        assertThat(first.minTime()).isEqualTo(T + 1000);
        assertThat(readAll(1)).containsExactly(postId);
    }

    @Test
    void firstPageIncludesPostsAheadOfTheAppClock() throws Exception {
        // score 来自 MySQL 的时钟，可能比应用快
        long postId = inbox(1, System.currentTimeMillis() + 60_000);

        assertThat(read(null, 0, 20).ids()).containsExactly(postId);
    }

    @Test
    void emptyInboxAndInvalidParams() throws Exception {
        assertThat(read(null, 0, 20)).matches(p -> p.ids().isEmpty() && p.minTime() == 0 && p.offset() == 0);
        assertThat(read(null, 999_999, 20)).matches(p -> p.ids().isEmpty() && p.minTime() == 0);

        mvc.perform(get("/posts/feed")).andExpect(status().isUnauthorized());
        for (String query : List.of("offset=-1", "offset=abc", "max=abc")) {
            mvc.perform(get("/posts/feed?" + query).header(HttpHeaders.AUTHORIZATION, "Bearer " + reader))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400));
        }
    }

    // ---------------------------------------------------------------- 工具方法

    private record Page(List<Long> ids, long minTime, int offset, String body) {
    }

    private Page read(Long max, int offset, int size) throws Exception {
        String body = mvc.perform(get("/posts/feed?offset=" + offset + "&size=" + size + (max == null ? "" : "&max=" + max))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + reader))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Number> ids = JsonPath.read(body, "$.items[*].id");
        return new Page(ids.stream().map(Number::longValue).toList(),
                ((Number) JsonPath.read(body, "$.minTime")).longValue(), JsonPath.read(body, "$.offset"), body);
    }

    /** 像前端那样一直翻到 minTime 为 0，返回所有帖子 id。最多翻 20 页，防止死循环。 */
    private List<Long> readAll(int size) throws Exception {
        List<Long> ids = new ArrayList<>();
        Page page = read(null, 0, size);
        for (int i = 0; page.minTime() != 0; i++) {
            assertThat(i).as("翻页没有结束").isLessThan(20);
            ids.addAll(page.ids());
            page = read(page.minTime(), page.offset(), size);
        }
        return ids;
    }

    /** 插入一个帖子并放进读者的收件箱，返回帖子 id。 */
    private long inbox(long authorId, long score) {
        String title = PostCreateIntegrationTest.TITLE_PREFIX + "feed-" + System.nanoTime();
        jdbc.update("INSERT INTO post (user_id, type, title) VALUES (?, 2, ?)", authorId, title);
        long id = jdbc.queryForObject("SELECT id FROM post WHERE title = ?", Long.class, title);
        redis.opsForZSet().add(FEED, PostFeed.POST_MEMBER_PREFIX + id, score);
        return id;
    }
}
