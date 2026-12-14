package com.cshlands.perler_beads.api.voucher;

import java.time.Instant;

/**
 * 秒杀券的库存和时间，时间是左闭右开 [beginTime, endTime)。
 *
 * @param stock MySQL 里的剩余库存，只用于展示，能不能抢到以下单结果为准
 */
record SeckillVO(
        int stock,
        Instant beginTime,
        Instant endTime
) {
}
