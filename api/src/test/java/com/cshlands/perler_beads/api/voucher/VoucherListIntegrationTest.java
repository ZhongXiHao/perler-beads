package com.cshlands.perler_beads.api.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * GET /shops/{id}/vouchers：店铺在售的券。
 * <p>
 * 自己插入店铺和券，不用种子券：种子券的时间是建库时相对计算的，过一段时间就会结束。
 */
@SpringBootTest
@AutoConfigureMockMvc
class VoucherListIntegrationTest {

    private static final String SHOP_NAME = "测试券列表-店";
    private static final String OTHER_SHOP_NAME = "测试券列表-别的店";
    private static final int ON_SALE = 1;
    private static final int OFF_SHELF = 2;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoSpyBean
    private VoucherMapper voucherMapper;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private long shopId;
    private long otherShopId;

    @BeforeEach
    void insertShops() {
        shopId = insertShop(SHOP_NAME);
        otherShopId = insertShop(OTHER_SHOP_NAME);
    }

    @AfterEach
    void cleanUp() {
        for (long id : new long[] {shopId, otherShopId}) {
            jdbc.update("DELETE s FROM seckill_voucher s JOIN voucher v ON v.id = s.voucher_id WHERE v.shop_id = ?", id);
            jdbc.update("DELETE FROM voucher WHERE shop_id = ?", id);
            jdbc.update("DELETE FROM shop WHERE id = ?", id);
        }
    }

    @Test
    void returnsAllFields() throws Exception {
        long normal = insertVoucher(shopId, VoucherType.NORMAL, ON_SALE);
        Instant begin = now.minus(Duration.ofHours(1));
        Instant end = now.plus(Duration.ofHours(1));
        long seckill = insertSeckill(begin, end);

        vouchers("")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].id").value(seckill))
                .andExpect(jsonPath("$.items[0].shopId").value(shopId))
                .andExpect(jsonPath("$.items[0].title").value("标题"))
                .andExpect(jsonPath("$.items[0].subTitle").value("副标题"))
                .andExpect(jsonPath("$.items[0].rules").value("规则"))
                .andExpect(jsonPath("$.items[0].payValue").value(3990))
                .andExpect(jsonPath("$.items[0].actualValue").value(10000))
                .andExpect(jsonPath("$.items[0].type").value("SECKILL"))
                .andExpect(jsonPath("$.items[0].seckill.stock").value(100))
                .andExpect(jsonPath("$.items[0].seckill.beginTime").value(begin.toString()))
                .andExpect(jsonPath("$.items[0].seckill.endTime").value(end.toString()))
                .andExpect(jsonPath("$.items[0].status").doesNotExist())
                .andExpect(jsonPath("$.items[1].id").value(normal))
                .andExpect(jsonPath("$.items[1].type").value("NORMAL"))
                .andExpect(jsonPath("$.items[1].seckill").isEmpty());
    }

    @Test
    void endedSeckillIsHiddenButUpcomingIsShown() throws Exception {
        insertSeckill(now.minus(Duration.ofHours(2)), now.minus(Duration.ofSeconds(1)));
        long upcoming = insertSeckill(now.plus(Duration.ofHours(1)), now.plus(Duration.ofHours(2)));

        vouchers("")
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[*].id", contains((int) upcoming)));
    }

    @Test
    void offShelfAndOtherShopsVouchersAreHidden() throws Exception {
        insertVoucher(shopId, VoucherType.NORMAL, OFF_SHELF);
        insertVoucher(otherShopId, VoucherType.NORMAL, ON_SALE);

        vouchers("")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items", empty()));
    }

    @Test
    void seckillFirstThenNewestAcrossPages() throws Exception {
        long seckill1 = insertSeckill(now, now.plus(Duration.ofHours(1)));
        long normal1 = insertVoucher(shopId, VoucherType.NORMAL, ON_SALE);
        long seckill2 = insertSeckill(now, now.plus(Duration.ofHours(1)));
        long normal2 = insertVoucher(shopId, VoucherType.NORMAL, ON_SALE);
        long normal3 = insertVoucher(shopId, VoucherType.NORMAL, ON_SALE);

        vouchers("?page=1&size=2")
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.items[*].id", contains((int) seckill2, (int) seckill1)));
        vouchers("?page=2&size=2")
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.items[*].id", contains((int) normal3, (int) normal2)));
        vouchers("?page=3&size=2")
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.items[*].id", contains((int) normal1)));
        vouchers("?page=4&size=2")
                .andExpect(jsonPath("$.total").value(5))
                .andExpect(jsonPath("$.items", empty()));
    }

    @Test
    void itemsAndTotalUseTheSameTime() throws Exception {
        vouchers("").andExpect(status().isOk());

        ArgumentCaptor<Instant> itemsTime = ArgumentCaptor.captor();
        ArgumentCaptor<Instant> totalTime = ArgumentCaptor.captor();
        verify(voucherMapper).selectOnSaleByShopId(eq(shopId), itemsTime.capture(), anyInt(), anyInt());
        verify(voucherMapper).countOnSaleByShopId(eq(shopId), totalTime.capture());
        assertThat(totalTime.getValue()).isEqualTo(itemsTime.getValue());
    }

    @Test
    void unknownShopIsNotFound() throws Exception {
        mvc.perform(get("/shops/{id}/vouchers", Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SHOP_NOT_FOUND"));
    }

    private ResultActions vouchers(String query) throws Exception {
        return mvc.perform(get("/shops/" + shopId + "/vouchers" + query));
    }

    private long insertShop(String name) {
        jdbc.update("INSERT INTO shop (name, x, y) VALUES (?, 10, 20)", name);
        return jdbc.queryForObject("SELECT MAX(id) FROM shop WHERE name = ?", Long.class, name);
    }

    private long insertVoucher(long shopId, VoucherType type, int status) {
        jdbc.update("INSERT INTO voucher (shop_id, title, sub_title, rules, pay_value, actual_value, type, status) "
                + "VALUES (?, '标题', '副标题', '规则', 3990, 10000, ?, ?)", shopId, type.code(), status);
        return jdbc.queryForObject("SELECT MAX(id) FROM voucher WHERE shop_id = ?", Long.class, shopId);
    }

    private long insertSeckill(Instant begin, Instant end) {
        long id = insertVoucher(shopId, VoucherType.SECKILL, ON_SALE);
        jdbc.update("INSERT INTO seckill_voucher (voucher_id, stock, begin_time, end_time) "
                        + "VALUES (?, 100, FROM_UNIXTIME(?), FROM_UNIXTIME(?))",
                id, begin.getEpochSecond(), end.getEpochSecond());
        return id;
    }
}
