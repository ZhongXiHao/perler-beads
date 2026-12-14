package com.cshlands.perler_beads.api.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

import tools.jackson.databind.ObjectMapper;

/**
 * POST /shops/{id}/vouchers：店主发券。字段之间的规则见 {@link NewVoucherTest}。
 */
@SpringBootTest
@AutoConfigureMockMvc
class VoucherCreateIntegrationTest {

    private static final String SHOP_NAME = "测试发券-店";
    private static final long OWNER = 999_999_995L;
    private static final long OTHER_MERCHANT = 999_999_994L;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;
    @MockitoSpyBean
    private VoucherMapper voucherMapper;

    private final Instant begin = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofHours(1));
    private final Instant end = begin.plus(Duration.ofDays(1));
    private long shopId;
    private String ownerToken;
    private String otherToken;

    @BeforeEach
    void setUp() {
        ownerToken = sessions.create(new LoginUser(OWNER, "店主", "", LoginUser.ROLE_MERCHANT));
        otherToken = sessions.create(new LoginUser(OTHER_MERCHANT, "别的商家", "", LoginUser.ROLE_MERCHANT));
        jdbc.update("INSERT INTO shop (owner_id, name, x, y) VALUES (?, ?, 10, 20)", OWNER, SHOP_NAME);
        shopId = jdbc.queryForObject("SELECT MAX(id) FROM shop WHERE name = ?", Long.class, SHOP_NAME);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE s FROM seckill_voucher s JOIN voucher v ON v.id = s.voucher_id WHERE v.shop_id = ?", shopId);
        jdbc.update("DELETE FROM voucher WHERE shop_id = ?", shopId);
        jdbc.update("DELETE FROM shop WHERE id = ?", shopId);
        List.of(ownerToken, otherToken).forEach(sessions::remove);
    }

    @Test
    void createsSeckillVoucher() throws Exception {
        create(ownerToken, seckillRequest())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.shopId").value(shopId))
                .andExpect(jsonPath("$.title").value("标题"))
                .andExpect(jsonPath("$.subTitle").value("副标题"))
                .andExpect(jsonPath("$.rules").value("规则"))
                .andExpect(jsonPath("$.payValue").value(3990))
                .andExpect(jsonPath("$.actualValue").value(10000))
                .andExpect(jsonPath("$.type").value("SECKILL"))
                .andExpect(jsonPath("$.seckill.stock").value(100))
                .andExpect(jsonPath("$.seckill.beginTime").value(begin.toString()))
                .andExpect(jsonPath("$.seckill.endTime").value(end.toString()));

        // 从列表接口读出来，确认两张表都写对了
        mvc.perform(get("/shops/{id}/vouchers", shopId))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].title").value("标题"))
                .andExpect(jsonPath("$.items[0].subTitle").value("副标题"))
                .andExpect(jsonPath("$.items[0].rules").value("规则"))
                .andExpect(jsonPath("$.items[0].payValue").value(3990))
                .andExpect(jsonPath("$.items[0].actualValue").value(10000))
                .andExpect(jsonPath("$.items[0].seckill.stock").value(100))
                .andExpect(jsonPath("$.items[0].seckill.beginTime").value(begin.toString()))
                .andExpect(jsonPath("$.items[0].seckill.endTime").value(end.toString()));
    }

    @Test
    void createsNormalVoucherWithoutOptionalFields() throws Exception {
        Map<String, Object> body = normalRequest();
        body.remove("subTitle");
        body.remove("rules");

        create(ownerToken, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("NORMAL"))
                .andExpect(jsonPath("$.subTitle").value(""))
                .andExpect(jsonPath("$.rules").value(""))
                .andExpect(jsonPath("$.seckill").isEmpty());

        assertThat(voucherCount()).isEqualTo(1);
        assertThat(seckillCount()).isZero();
    }

    @Test
    void fractionalSecondsAreTruncatedNotRounded() throws Exception {
        // MySQL 的 DATETIME 会把 .600 进位到下一秒，响应和库里就不一致了
        Map<String, Object> body = seckillRequest();
        body.put("seckill", Map.of("stock", 1, "beginTime", begin.plusMillis(600).toString(), "endTime", end.toString()));

        create(ownerToken, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.seckill.beginTime").value(begin.toString()));
        mvc.perform(get("/shops/{id}/vouchers", shopId))
                .andExpect(jsonPath("$.items[0].seckill.beginTime").value(begin.toString()));
    }

    @Test
    void seckillInsertFailureRollsBackVoucher() throws Exception {
        doThrow(new QueryTimeoutException("测试：写 seckill_voucher 失败")).when(voucherMapper).insertSeckill(any());

        create(ownerToken, seckillRequest()).andExpect(status().isInternalServerError());

        assertThat(voucherCount()).isZero();
    }

    @Test
    void onlyOwnerCanCreate() throws Exception {
        create(otherToken, normalRequest())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SHOP_FORBIDDEN"));
        mvc.perform(post("/shops/{id}/vouchers", Long.MAX_VALUE)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(normalRequest())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SHOP_NOT_FOUND"));
        mvc.perform(post("/shops/{id}/vouchers", shopId)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(normalRequest())))
                .andExpect(status().isUnauthorized());

        assertThat(voucherCount()).isZero();
    }

    @Test
    void crossFieldRulesHaveTheirOwnCode() throws Exception {
        Map<String, Object> body = normalRequest();
        body.put("payValue", 10000);

        create(ownerToken, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VOUCHER_FIELDS_INVALID"))
                .andExpect(jsonPath("$.detail").value("售价必须低于抵扣金额"));
    }

    @Test
    void invalidFieldsAreReported() throws Exception {
        expectFieldError("type", null, "type");
        expectFieldError("title", "　", "title");
        expectFieldError("title", "a".repeat(65), "title");
        expectFieldError("subTitle", "a".repeat(256), "subTitle");
        expectFieldError("rules", "a".repeat(1025), "rules");
        for (String field : List.of("payValue", "actualValue")) {
            expectFieldError(field, null, field);
            expectFieldError(field, 0, field);
            expectFieldError(field, 1_000_001, field);
        }
        // 嵌套对象里的注解要靠外层的 @Valid 才会生效
        String begin = this.begin.toString();
        String end = this.end.toString();
        expectFieldError("seckill", Map.of("beginTime", begin, "endTime", end), "seckill.stock");
        expectFieldError("seckill", Map.of("stock", 0, "beginTime", begin, "endTime", end), "seckill.stock");
        expectFieldError("seckill", Map.of("stock", 100_001, "beginTime", begin, "endTime", end), "seckill.stock");
        expectFieldError("seckill", Map.of("stock", 1, "endTime", end), "seckill.beginTime");
        expectFieldError("seckill", Map.of("stock", 1, "beginTime", begin), "seckill.endTime");

        assertThat(voucherCount()).isZero();
    }

    @Test
    void boundaryValuesAreAccepted() throws Exception {
        Map<String, Object> body = seckillRequest();
        body.put("payValue", 1);
        body.put("actualValue", 1_000_000);
        body.put("seckill", Map.of("stock", 100_000, "beginTime", begin.toString(), "endTime", end.toString()));

        create(ownerToken, body).andExpect(status().isCreated());
    }

    private void expectFieldError(String field, Object value, String errorField) throws Exception {
        Map<String, Object> body = seckillRequest();
        body.put(field, value);
        create(ownerToken, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.errors[*].field", hasItem(errorField)));
    }

    private static Map<String, Object> normalRequest() {
        Map<String, Object> body = new HashMap<>();
        body.put("type", "NORMAL");
        body.put("title", " 标题 ");
        body.put("subTitle", "副标题");
        body.put("rules", "规则");
        body.put("payValue", 3990);
        body.put("actualValue", 10000);
        return body;
    }

    private Map<String, Object> seckillRequest() {
        Map<String, Object> body = normalRequest();
        body.put("type", "SECKILL");
        body.put("seckill", Map.of("stock", 100, "beginTime", begin.toString(), "endTime", end.toString()));
        return body;
    }

    private ResultActions create(String token, Map<String, Object> body) throws Exception {
        return mvc.perform(post("/shops/{id}/vouchers", shopId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    private int voucherCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM voucher WHERE shop_id = ?", Integer.class, shopId);
    }

    private int seckillCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM seckill_voucher s JOIN voucher v ON v.id = s.voucher_id "
                + "WHERE v.shop_id = ?", Integer.class, shopId);
    }
}
