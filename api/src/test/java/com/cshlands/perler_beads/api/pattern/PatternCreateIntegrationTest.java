package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * POST /patterns 集成测试，连本地 docker compose 起的 MySQL 和 Redis。
 * 以种子用户 1 的身份创建，标题统一带 TITLE_PREFIX，测试结束后按前缀删掉。
 * <p>
 * 用到的色号（MARD）：1 = A1，142 = F5，190 = H7。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternCreateIntegrationTest {

    private static final String TITLE_PREFIX = "it-create-";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper json;

    private String token;

    @BeforeEach
    void login() {
        token = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", Long.class, TITLE_PREFIX + "%");
        for (Long id : ids) {
            jdbc.update("DELETE FROM pattern_color WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern WHERE id = ?", id);
        }
        sessions.remove(token);
    }

    @Test
    void createsDraftAndKeepsPaletteOrder() throws Exception {
        // palette 故意不按色卡顺序：H7(190) 在 F5(142) 前面
        // grid [1,0,1,2,2,2]：值 1 → H7 两格，值 2 → F5 三格，一格空
        String body = create(request("order", 3, 2, List.of(190, 142), new byte[]{1, 0, 1, 2, 2, 2}))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, matchesPattern(".*/patterns/\\d+$")))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.beadSize").value("STANDARD"))
                .andExpect(jsonPath("$.style").value("UNCATEGORIZED"))
                .andExpect(jsonPath("$.beadCount").value(5))
                .andExpect(jsonPath("$.colorCount").value(2))
                .andExpect(jsonPath("$.palette[0].code").value("H7"))
                .andExpect(jsonPath("$.palette[1].code").value("F5"))
                .andExpect(jsonPath("$.grid").value("AQABAgIC"))
                .andExpect(jsonPath("$.author.id").value(1))
                .andExpect(jsonPath("$.createTime", endsWith("Z")))
                .andReturn().getResponse().getContentAsString();

        long id = ((Number) JsonPath.read(body, "$.id")).longValue();
        Map<Integer, Integer> counts = jdbc.query("SELECT color_id, cnt FROM pattern_color WHERE pattern_id = ?",
                rs -> {
                    Map<Integer, Integer> m = new java.util.HashMap<>();
                    while (rs.next()) {
                        m.put(rs.getInt(1), rs.getInt(2));
                    }
                    return m;
                }, id);
        assertThat(counts).containsExactlyInAnyOrderEntriesOf(Map.of(190, 2, 142, 3));
    }

    @Test
    void emptyGridIsAllowedAndWritesNoColorRows() throws Exception {
        String body = create(request("empty", 2, 1, List.of(1), new byte[]{0, 0}))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.beadCount").value(0))
                .andExpect(jsonPath("$.colorCount").value(0))
                .andReturn().getResponse().getContentAsString();

        long id = ((Number) JsonPath.read(body, "$.id")).longValue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pattern_color WHERE pattern_id = ?", Integer.class, id))
                .isZero();
    }

    @Test
    void gridValuesAbove127AreReadAsUnsigned() throws Exception {
        List<Integer> palette = IntStream.rangeClosed(1, 200).boxed().toList();
        create(request("unsigned", 2, 2, palette, new byte[]{(byte) 200, 1, 0, (byte) 128}))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.beadCount").value(3))
                .andExpect(jsonPath("$.colorCount").value(3));
    }

    @Test
    void lastPaletteColorIsUsable() throws Exception {
        // 调色板 2 色时，值 2 合法（差一错误的回归测试）
        create(request("last", 1, 1, List.of(142, 190), new byte[]{2}))
                .andExpect(status().isCreated());
    }

    @Test
    void gridLengthMismatchIsRejected() throws Exception {
        create(request("len", 3, 2, List.of(142), new byte[]{1, 1}))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PATTERN_GRID_INVALID"));
    }

    @Test
    void gridValueBeyondPaletteIsRejected() throws Exception {
        create(request("beyond", 1, 1, List.of(142), new byte[]{2}))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PATTERN_GRID_INVALID"));
    }

    @Test
    void duplicatePaletteColorIsRejected() throws Exception {
        create(request("dup", 1, 1, List.of(142, 142), new byte[]{1}))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PATTERN_PALETTE_INVALID"));
    }

    @Test
    void unknownPaletteColorIsRejected() throws Exception {
        create(request("unknown", 1, 1, List.of(99999), new byte[]{1}))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PATTERN_PALETTE_INVALID"));
    }

    @Test
    void missingPaletteFailsValidation() throws Exception {
        Map<String, Object> req = new java.util.HashMap<>(request("nopal", 1, 1, List.of(1), new byte[]{1}));
        req.remove("palette");
        create(req)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.errors[0].field").value("palette"));
    }

    @Test
    void requiresLogin() throws Exception {
        mvc.perform(post("/patterns").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(request("anon", 1, 1, List.of(1), new byte[]{1}))))
                .andExpect(status().isUnauthorized());
    }

    private ResultActions create(Map<String, Object> request) throws Exception {
        return mvc.perform(post("/patterns")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(request)));
    }

    private static Map<String, Object> request(String title, int width, int height, List<Integer> palette, byte[] grid) {
        return Map.of(
                "title", TITLE_PREFIX + title,
                "width", width,
                "height", height,
                "brand", "MARD",
                "palette", palette,
                "grid", Base64.getEncoder().encodeToString(grid));
    }
}
