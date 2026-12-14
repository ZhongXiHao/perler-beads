package com.cshlands.perler_beads.api.voucher;

import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** 插入 seckill_voucher 的参数。 */
@Getter
class NewSeckill {
    /** 插入 voucher 拿到自增 id 后再设置。 */
    @Setter
    private Long voucherId;
    private final int stock;
    private final Instant beginTime;
    private final Instant endTime;

    NewSeckill(int stock, Instant beginTime, Instant endTime) {
        this.stock = stock;
        this.beginTime = beginTime;
        this.endTime = endTime;
    }
}
