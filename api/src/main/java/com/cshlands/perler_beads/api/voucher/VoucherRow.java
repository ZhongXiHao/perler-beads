package com.cshlands.perler_beads.api.voucher;

import java.time.Instant;

/**
 * 券和秒杀信息，普通券的 stock、beginTime、endTime 为 null。
 */
record VoucherRow(
        Long id,
        Long shopId,
        String title,
        String subTitle,
        String rules,
        long payValue,
        long actualValue,
        VoucherType type,
        Integer stock,
        Instant beginTime,
        Instant endTime
) {
}
