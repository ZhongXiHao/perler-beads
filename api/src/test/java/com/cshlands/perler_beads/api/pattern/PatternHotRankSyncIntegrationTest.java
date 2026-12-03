package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * 发布、撤回对热门图纸榜 rank:pattern:hot 的同步。
 * <p>
 * 图纸通过接口新建（标题前缀 it-ranksync-），作者是种子用户 1，用户 2 用来测写权限。
 * PatternHotRank、StringRedisTemplate 用 spy：默认走真实逻辑，只有模拟交错和 Redis 故障的用例改它们的行为。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternHotRankSyncIntegrationTest {

    private static final String TITLE_PREFIX = "it-ranksync-";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper json;
    @Autowired
    private PatternMapper patternMapper;
    @MockitoSpyBean
    private StringRedisTemplate redis;
    @MockitoSpyBean
    private PatternHotRank hotRank;

    private final List<String> tokens = new ArrayList<>();
    private String authorToken;
    private String otherToken;

    @BeforeEach
    void setUp() {
        authorToken = login(1);
        otherToken = login(2);
    }

    @AfterEach
    void cleanUp() {
        reset(redis, hotRank);
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", Long.class, TITLE_PREFIX + "%");
        for (Long id : ids) {
            jdbc.update("DELETE FROM pattern_color WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern WHERE id = ?", id);
            redis.opsForZSet().remove(PatternHotRank.HOT_RANK_KEY, String.valueOf(id));
        }
        tokens.forEach(sessions::remove);
    }

    @Test
    void publishAddsToRankWithComputedScore() throws Exception {
        long id = create("publish", "AQ==");
        assertThat(score(id)).isNull();   // 草稿不在榜上

        action(authorToken, id, "publish").andExpect(status().isOk());

        assertThat(score(id)).isCloseTo(expectedScore(id), within(1e-9));
    }

    @Test
    void unpublishRemovesFromRank() throws Exception {
        long id = create("unpublish", "AQ==");
        action(authorToken, id, "publish").andExpect(status().isOk());

        action(authorToken, id, "unpublish").andExpect(status().isOk());

        assertThat(score(id)).isNull();
    }

    @Test
    void republishInheritsHeat() throws Exception {
        long id = create("republish", "AQ==");
        action(authorToken, id, "publish").andExpect(status().isOk());
        double firstScore = score(id);
        // 撤回期间收藏和引用都保留；publish_time 只在第一次发布时写
        jdbc.update("UPDATE pattern SET favorites = 9, ref_count = 2 WHERE id = ?", id);
        action(authorToken, id, "unpublish").andExpect(status().isOk());

        action(authorToken, id, "publish").andExpect(status().isOk());

        assertThat(score(id)).isCloseTo(expectedScore(id), within(1e-9)).isGreaterThan(firstScore);
    }

    @Test
    void idempotentCallsSyncToCurrentState() throws Exception {
        long id = create("idempotent", "AQ==");
        action(authorToken, id, "publish").andExpect(status().isOk());
        // 榜单因为某种原因丢了这条：重复发布按当前状态补回来
        redis.opsForZSet().remove(PatternHotRank.HOT_RANK_KEY, String.valueOf(id));
        action(authorToken, id, "publish").andExpect(status().isOk());
        assertThat(score(id)).isCloseTo(expectedScore(id), within(1e-9));

        action(authorToken, id, "unpublish").andExpect(status().isOk());
        action(authorToken, id, "unpublish").andExpect(status().isOk());
        assertThat(score(id)).isNull();
    }

    @Test
    void failedPublishDoesNotTouchRank() throws Exception {
        long empty = create("empty", "AA==");   // 唯一的格子是空的：空图纸
        action(authorToken, empty, "publish")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATTERN_EMPTY"));
        assertThat(score(empty)).isNull();

        long offShelf = create("offshelf", "AQ==");
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", PatternStatus.OFF_SHELF.code(), offShelf);
        action(authorToken, offShelf, "publish")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATTERN_STATUS_INVALID"));
        assertThat(score(offShelf)).isNull();
    }

    @Test
    void failedUnpublishDoesNotTouchRank() throws Exception {
        long id = create("forbidden", "AQ==");
        action(authorToken, id, "publish").andExpect(status().isOk());
        double before = score(id);

        // 别人撤回作者已发布的图纸：403，榜单不变
        action(otherToken, id, "unpublish").andExpect(status().isForbidden());

        assertThat(score(id)).isEqualTo(before);
    }

    @Test
    void unpublishInterleavedWithPublishKeepsPublishedPatternOnRank() throws Exception {
        long id = create("race", "AQ==");
        action(authorToken, id, "publish").andExpect(status().isOk());

        // 撤回的 UPDATE 已经执行、同步榜单之前，另一个请求完成了一次完整的发布（UPDATE 加写榜单）。
        // 撤回如果直接 ZREM，会把已发布的图纸移出榜单。
        AtomicBoolean interleaved = new AtomicBoolean();
        doAnswer(invocation -> {
            if (interleaved.compareAndSet(false, true)) {
                CompletableFuture.runAsync(() -> {
                    try {
                        action(authorToken, id, "publish").andExpect(status().isOk());
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }).join();
            }
            return invocation.callRealMethod();
        }).when(hotRank).addOrUpdatePatternScore(anyLong());
        doAnswer(invocation -> {
            if (interleaved.compareAndSet(false, true)) {
                CompletableFuture.runAsync(() -> {
                    try {
                        action(authorToken, id, "publish").andExpect(status().isOk());
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }).join();
            }
            return invocation.callRealMethod();
        }).when(hotRank).deletePatternScore(anyLong());

        action(authorToken, id, "unpublish").andExpect(status().isOk());

        assertThat(interleaved).isTrue();
        assertThat(dbStatus(id)).isEqualTo(PatternStatus.PUBLISHED.code());
        assertThat(score(id)).isCloseTo(expectedScore(id), within(1e-9));
    }

    @Test
    void redisFailureDoesNotFailPublishOrUnpublish() throws Exception {
        long id = create("redis-down", "AQ==");
        doThrow(new RedisConnectionFailureException("模拟 Redis 故障")).when(redis).opsForZSet();

        action(authorToken, id, "publish").andExpect(status().isOk());
        assertThat(dbStatus(id)).isEqualTo(PatternStatus.PUBLISHED.code());
        action(authorToken, id, "unpublish").andExpect(status().isOk());
        assertThat(dbStatus(id)).isEqualTo(PatternStatus.DRAFT.code());
    }

    // ---------------------------------------------------------------- 工具

    private String login(long userId) {
        String token = sessions.create(new LoginUser(userId, "用户" + userId, "", LoginUser.ROLE_USER));
        tokens.add(token);
        return token;
    }

    /** 1×1 的草稿；grid "AQ==" 是一颗豆，"AA==" 是空格子。 */
    private long create(String title, String grid) throws Exception {
        String response = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", TITLE_PREFIX + title,
                                "width", 1,
                                "height", 1,
                                "brand", "MARD",
                                "palette", List.of(1),
                                "grid", grid))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    private ResultActions action(String token, long id, String name) throws Exception {
        return mvc.perform(post("/patterns/{id}/" + name, id).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private Double score(long id) {
        return redis.opsForZSet().score(PatternHotRank.HOT_RANK_KEY, String.valueOf(id));
    }

    /** 按库里的当前数据算出的分数。 */
    private double expectedScore(long id) {
        return PatternHotRank.calculateScore(patternMapper.selectPatternById(id));
    }

    private int dbStatus(long id) {
        return jdbc.queryForObject("SELECT status FROM pattern WHERE id = ?", Integer.class, id);
    }
}
