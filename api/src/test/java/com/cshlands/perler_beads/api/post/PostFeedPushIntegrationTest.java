package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.user.FollowQuery;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * 发帖后推送到粉丝的收件箱 feed:{粉丝 id}。
 * <p>
 * 种子数据里用户 1 的粉丝是 2、3，用户 4 没有粉丝。需要整个收件箱由测试控制时，用一个不存在的粉丝 {@link #FAKE_FAN}
 * （follow 表没有外键），不动种子用户的收件箱。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostFeedPushIntegrationTest {

    private static final long FAKE_FAN = 999_999_999L;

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
    @Autowired
    private TransactionTemplate tx;
    @MockitoSpyBean
    private FollowQuery followQuery;

    private String token1;
    private String token4;

    @BeforeEach
    void setUp() {
        token1 = sessions.create(new LoginUser(1, "u1", "", LoginUser.ROLE_USER));
        token4 = sessions.create(new LoginUser(4, "u4", "", LoginUser.ROLE_USER));
        jdbc.update("INSERT INTO follow (user_id, follow_user_id) VALUES (?, 1)", FAKE_FAN);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM follow WHERE user_id = ?", FAKE_FAN);
        PostCreateIntegrationTest.cleanUp(jdbc, redis);
        redis.delete(feed(FAKE_FAN));
        sessions.remove(token1);
        sessions.remove(token4);
    }

    @Test
    void pushesToEveryFanWithCreateTimeAsScore() throws Exception {
        String body = create(token1);
        String member = member(body);
        double createTime = Instant.parse(JsonPath.<String>read(body, "$.createTime")).toEpochMilli();

        for (long fan : List.of(2L, 3L, FAKE_FAN)) {
            assertThat(score(fan, member)).as("粉丝 %d", fan).isEqualTo(createTime);
        }
        // 作者自己、没关注作者的人收不到
        assertThat(score(1, member)).isNull();
        assertThat(score(4, member)).isNull();
    }

    @Test
    void authorWithoutFansPushesNothing() throws Exception {
        String member = member(create(token4));

        for (String key : redis.keys(PostFeed.FEED_KEY_PREFIX + "*")) {
            assertThat(redis.opsForZSet().score(key, member)).as(key).isNull();
        }
    }

    @Test
    void keepsOnlyTheNewestEntries() throws Exception {
        Set<TypedTuple<String>> old = new HashSet<>();
        for (int i = 1; i <= PostFeed.FEED_MAX_SIZE; i++) {
            old.add(new DefaultTypedTuple<>("post:old-" + i, (double) i));   // score 越小越旧
        }
        redis.opsForZSet().add(feed(FAKE_FAN), old);

        String member = member(create(token1));

        assertThat(redis.opsForZSet().zCard(feed(FAKE_FAN))).isEqualTo(PostFeed.FEED_MAX_SIZE);
        assertThat(score(FAKE_FAN, member)).isNotNull();
        assertThat(score(FAKE_FAN, "post:old-1")).isNull();   // 只挤掉最旧的一条
        assertThat(score(FAKE_FAN, "post:old-2")).isNotNull();
    }

    @Test
    void pushesOnlyAfterCommit() {
        // MockMvc 和测试在同一个线程，发帖的 @Transactional 会加入这里的事务
        tx.executeWithoutResult(status -> {
            try {
                create(token1);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            assertThat(redis.hasKey(feed(FAKE_FAN))).as("提交之前").isFalse();
            status.setRollbackOnly();
        });

        assertThat(redis.hasKey(feed(FAKE_FAN))).as("回滚之后").isFalse();
    }

    @Test
    void pushFailureDoesNotFailThePost() throws Exception {
        doThrow(new IllegalStateException("模拟推送失败")).when(followQuery).getFanIds(anyLong());

        String body = create(token1);   // 仍然 201

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM post WHERE id = ?", Integer.class,
                JsonPath.<Integer>read(body, "$.id"))).isEqualTo(1);
        assertThat(redis.hasKey(feed(FAKE_FAN))).isFalse();
    }

    // ---------------------------------------------------------------- 工具方法

    private String create(String token) throws Exception {
        return mvc.perform(post("/posts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(PostCreateIntegrationTest.request(PostType.SHOWCASE, "feed",
                                List.of(PostCreateIntegrationTest.IMG1), null, null))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    private static String member(String body) {
        return "post:" + JsonPath.read(body, "$.id");
    }

    private static String feed(long userId) {
        return "feed:" + userId;
    }

    private Double score(long userId, String member) {
        return redis.opsForZSet().score(feed(userId), member);
    }
}
