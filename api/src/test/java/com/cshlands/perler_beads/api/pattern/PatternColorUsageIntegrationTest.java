package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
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

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * GET /patterns/{id}/colors：用色统计和采购清单。
 * <p>
 * 默认图纸是 5×5：palette [A1(1), H7(190), F5(142)]，H7 画 3 格、F5 画 20 格、其余空格，A1 没画上去。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternColorUsageIntegrationTest {

    private static final String TITLE_PREFIX = "it-colors-";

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

    private String authorToken;

    @BeforeEach
    void login() {
        authorToken = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", Long.class, TITLE_PREFIX + "%");
        for (Long id : ids) {
            jdbc.update("DELETE FROM pattern_color WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern WHERE id = ?", id);
            redis.delete(List.of("cache:pattern:" + id, "cache:pattern:data:" + id, "cache:pattern:stat:" + id));   // GET 写入的缓存
        }
        sessions.remove(authorToken);
    }

    @Test
    void listsOnlyUsedColorsSortedByCountWithFivePercentExtra() throws Exception {
        long id = createDefault();

        mvc.perform(asAuthor(id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.beadCount").value(23))
                .andExpect(jsonPath("$.items.length()").value(2))   // A1 在 palette 里但没画，不出现
                // 按用量倒序：F5 20 颗在前
                .andExpect(jsonPath("$.items[0].colorId").value(142))
                .andExpect(jsonPath("$.items[0].code").value("F5"))
                .andExpect(jsonPath("$.items[0].hex").value("#E7002F"))
                .andExpect(jsonPath("$.items[0].count").value(20))
                .andExpect(jsonPath("$.items[0].purchase").value(21))  // 20 × 1.05 = 21，正好整数
                .andExpect(jsonPath("$.items[1].colorId").value(190))
                .andExpect(jsonPath("$.items[1].count").value(3))
                .andExpect(jsonPath("$.items[1].purchase").value(4));  // 3 × 1.05 = 3.15，向上取整
    }

    @Test
    void sameCountIsOrderedByColorId() throws Exception {
        // H7(190) 和 F5(142) 各 2 格
        long id = create(2, 2, List.of(190, 142), new byte[]{1, 1, 2, 2});

        mvc.perform(asAuthor(id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].colorId").value(142))
                .andExpect(jsonPath("$.items[1].colorId").value(190));
    }

    @Test
    void emptyPatternReturnsEmptyItems() throws Exception {
        long id = create(2, 1, List.of(1), new byte[]{0, 0});

        mvc.perform(asAuthor(id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.beadCount").value(0))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void visibilityFollowsPatternDetail() throws Exception {
        long id = createDefault();

        // 草稿：匿名 404
        mvc.perform(get("/patterns/{id}/colors", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));

        // 已发布：匿名可见（公开接口，不能是 401）。直接改库绕过了发布接口，要像发布一样删掉元数据缓存，
        // 否则读到的是上一步缓存的草稿
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", PatternStatus.PUBLISHED.code(), id);
        redis.delete("cache:pattern:" + id);
        mvc.perform(get("/patterns/{id}/colors", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2));

        // 已删除：作者也 404
        jdbc.update("UPDATE pattern SET deleted = 1 WHERE id = ?", id);
        redis.delete("cache:pattern:" + id);
        mvc.perform(asAuthor(id)).andExpect(status().isNotFound());
    }

    @Test
    void unknownIdIsNotFound() throws Exception {
        mvc.perform(get("/patterns/{id}/colors", Long.MAX_VALUE)).andExpect(status().isNotFound());
        redis.delete("cache:pattern:" + Long.MAX_VALUE);   // 不存在也会缓存空值标记
    }

    @Test
    void nonPositiveIdIsNotFoundWithoutCaching() throws Exception {
        mvc.perform(get("/patterns/{id}/colors", -5)).andExpect(status().isNotFound());
        mvc.perform(get("/patterns/{id}/colors", 0)).andExpect(status().isNotFound());

        // 不可能存在的 id 不写空值标记
        assertThat(redis.hasKey("cache:pattern:-5")).isFalse();
        assertThat(redis.hasKey("cache:pattern:0")).isFalse();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder asAuthor(long id) {
        return get("/patterns/{id}/colors", id).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken);
    }

    /** 5×5：值 2（H7）3 格，值 3（F5）20 格，2 格空，值 1（A1）没用到。 */
    private long createDefault() throws Exception {
        List<Byte> cells = new ArrayList<>();
        cells.addAll(Collections.nCopies(3, (byte) 2));
        cells.addAll(Collections.nCopies(20, (byte) 3));
        cells.addAll(Collections.nCopies(2, (byte) 0));
        byte[] grid = new byte[cells.size()];
        for (int i = 0; i < grid.length; i++) {
            grid[i] = cells.get(i);
        }
        return create(5, 5, List.of(1, 190, 142), grid);
    }

    private long create(int width, int height, List<Integer> palette, byte[] grid) throws Exception {
        String response = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", TITLE_PREFIX + "p",
                                "width", width,
                                "height", height,
                                "brand", "MARD",
                                "palette", palette,
                                "grid", Base64.getEncoder().encodeToString(grid)))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }
}
