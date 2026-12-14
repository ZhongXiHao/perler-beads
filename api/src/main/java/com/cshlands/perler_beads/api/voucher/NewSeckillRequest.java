package com.cshlands.perler_beads.api.voucher;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;

record NewSeckillRequest(
        @NotNull(message = "秒杀库存不能为空")
        @Min(value = 1, message = "秒杀库存必须大于等于 1")
        @Max(value = 100_000, message = "秒杀库存必须小于等于 100000")
        Integer stock,

        @NotNull(message = "秒杀开始时间不能为空")
        Instant beginTime,

        @NotNull(message = "秒杀结束时间不能为空")
        Instant endTime
) {
}
