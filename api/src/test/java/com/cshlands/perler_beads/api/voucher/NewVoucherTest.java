package com.cshlands.perler_beads.api.voucher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.cshlands.perler_beads.api.common.exception.BizException;

/**
 * 发券时字段之间的规则，当前时间固定，不连数据库。
 */
class NewVoucherTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00.500Z");

    @Test
    void normalVoucherHasNoSeckill() {
        NewVoucher voucher = NewVoucher.fromRequest(1, request(VoucherType.NORMAL, 100, 101, null), NOW);

        assertThat(voucher.getShopId()).isEqualTo(1);
        assertThat(voucher.getSeckill()).isNull();
    }

    @Test
    void payValueMustBeLowerThanActualValue() {
        assertInvalid(request(VoucherType.NORMAL, 100, 100, null), "售价必须低于抵扣金额");
        assertInvalid(request(VoucherType.NORMAL, 101, 100, null), "售价必须低于抵扣金额");
    }

    @Test
    void seckillMustMatchType() {
        assertInvalid(request(VoucherType.SECKILL, 100, 200, null), "秒杀券必须包含秒杀信息");
        assertInvalid(request(VoucherType.NORMAL, 100, 200, seckill("2026-12-15T11:00:00Z", "2026-12-15T12:00:00Z")),
                "非秒杀券不能包含秒杀信息");
    }

    @Test
    void timesAreTruncatedToSeconds() {
        NewSeckill seckill = NewVoucher.fromRequest(1,
                seckillRequest("2026-12-15T11:00:00.600Z", "2026-12-15T12:00:00.999Z"), NOW).getSeckill();

        assertThat(seckill.getBeginTime()).isEqualTo("2026-12-15T11:00:00Z");
        assertThat(seckill.getEndTime()).isEqualTo("2026-12-15T12:00:00Z");
    }

    @Test
    void beginMustBeBeforeEnd() {
        assertInvalid(seckillRequest("2026-12-15T12:00:00Z", "2026-12-15T12:00:00Z"), "秒杀券的开始时间必须早于结束时间");
        // 截断之后相等，也不行
        assertInvalid(seckillRequest("2026-12-15T12:00:00.1Z", "2026-12-15T12:00:00.9Z"), "秒杀券的开始时间必须早于结束时间");
    }

    @Test
    void endMustBeAfterNow() {
        // 截断后是 10:00:00，已经早于 NOW（10:00:00.5）
        assertInvalid(seckillRequest("2026-12-15T09:00:00Z", "2026-12-15T10:00:00.900Z"), "秒杀券的结束时间必须晚于当前时间");

        Instant wholeSecond = Instant.parse("2026-12-15T10:00:00Z");
        // 秒杀时间左闭右开，正好等于现在就是已经结束
        assertThatThrownBy(() -> NewVoucher.fromRequest(1,
                seckillRequest("2026-12-15T09:00:00Z", "2026-12-15T10:00:00Z"), wholeSecond))
                .isInstanceOf(BizException.class);
        // 开始时间早于现在表示立即开始
        assertThat(NewVoucher.fromRequest(1,
                seckillRequest("2026-12-15T09:00:00Z", "2026-12-15T10:00:01Z"), wholeSecond)).isNotNull();
    }

    private static void assertInvalid(NewVoucherRequest request, String message) {
        assertThatThrownBy(() -> NewVoucher.fromRequest(1, request, NOW))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(VoucherErrorCode.VOUCHER_FIELDS_INVALID))
                .hasMessage(message);
    }

    private static NewVoucherRequest seckillRequest(String begin, String end) {
        return request(VoucherType.SECKILL, 100, 200, seckill(begin, end));
    }

    private static NewSeckillRequest seckill(String begin, String end) {
        return new NewSeckillRequest(10, Instant.parse(begin), Instant.parse(end));
    }

    private static NewVoucherRequest request(VoucherType type, long payValue, long actualValue, NewSeckillRequest seckill) {
        return new NewVoucherRequest(type, "标题", null, null, payValue, actualValue, seckill);
    }
}
