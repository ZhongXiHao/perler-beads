package com.cshlands.perler_beads.api.voucher;

import com.cshlands.perler_beads.api.common.exception.BizException;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** 插入 voucher 的参数，只能由 {@link #fromRequest} 创建，创建出来的数据一定符合规则。 */
@Getter
class NewVoucher {
    @Setter
    private Long id;
    private Long shopId;
    private String title;
    private String subTitle;
    private String rules;
    private long payValue; // 售价，单位 分
    private long actualValue; // 抵扣金额，单位 分
    private VoucherType type;
    private NewSeckill seckill; // 秒杀信息，若不是秒杀券则为 null

    private NewVoucher() {
    }

    /**
     * 检查字段之间的规则并转换，不符合时抛 VOUCHER_FIELDS_INVALID。
     *
     * @param now 当前时间，由调用方传入，方便测试边界
     */
    static NewVoucher fromRequest(long shopId, NewVoucherRequest request, Instant now) {
        if (request.payValue() >= request.actualValue()) {
            throw new BizException(VoucherErrorCode.VOUCHER_FIELDS_INVALID, "售价必须低于抵扣金额");
        }
        // seckill 和 type 是否匹配
        validateVoucherType(request);

        NewSeckill seckill = toSeckill(request, now);

        NewVoucher voucher = new NewVoucher();
        voucher.shopId = shopId;
        voucher.title = request.title();
        voucher.subTitle = request.subTitle();
        voucher.rules = request.rules();
        voucher.payValue = request.payValue();
        voucher.actualValue = request.actualValue();
        voucher.type = request.type();
        voucher.seckill = seckill;

        return voucher;
    }

    private static void validateVoucherType(NewVoucherRequest request) {
        if (VoucherType.SECKILL == request.type() && request.seckill() == null) {
            throw new BizException(VoucherErrorCode.VOUCHER_FIELDS_INVALID, "秒杀券必须包含秒杀信息");
        }
        if (request.seckill() != null && request.type() != VoucherType.SECKILL) {
            throw new BizException(VoucherErrorCode.VOUCHER_FIELDS_INVALID, "非秒杀券不能包含秒杀信息");
        }
    }

    /** 检查秒杀时间并转换，普通券返回 null。 */
    private static NewSeckill toSeckill(NewVoucherRequest request, Instant now) {
        if (request.seckill() == null) {
            return null;
        }
        // 先截断到秒再检查：DATETIME 没有小数位，MySQL 会四舍五入，存进去的就和检查过的不一样了
        Instant begin = request.seckill().beginTime().truncatedTo(ChronoUnit.SECONDS);
        Instant end = request.seckill().endTime().truncatedTo(ChronoUnit.SECONDS);
        if (!begin.isBefore(end)) {
            throw new BizException(VoucherErrorCode.VOUCHER_FIELDS_INVALID, "秒杀券的开始时间必须早于结束时间");
        }
        if (!end.isAfter(now)) {
            throw new BizException(VoucherErrorCode.VOUCHER_FIELDS_INVALID, "秒杀券的结束时间必须晚于当前时间");
        }
        return new NewSeckill(request.seckill().stock(), begin, end);
    }
}
