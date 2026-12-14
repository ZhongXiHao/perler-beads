package com.cshlands.perler_beads.api.voucher;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 发券请求。这里只放单个字段的规则，字段之间的规则见 {@link NewVoucher#fromRequest}。
 */
record NewVoucherRequest(
        @NotNull(message = "类型不能为空")
        VoucherType type,

        @NotBlank(message = "标题不能为空")
        @Size(max = 64, message = "标题长度不能超过 64 个字符")
        String title,

        @Size(max = 255, message = "副标题长度不能超过 255 个字符")
        String subTitle,

        @Size(max = 1024, message = "使用规则长度不能超过 1024 个字符")
        String rules,

        @NotNull(message = "售价不能为空")
        @Min(value = 1, message = "售价必须大于 0")
        @Max(value = 1_000_000, message = "售价必须小于等于 1 万元")
        Long payValue, // 售价，单位 分

        @NotNull(message = "抵扣金额不能为空")
        @Min(value = 1, message = "抵扣金额必须大于 0")
        @Max(value = 1_000_000, message = "抵扣金额必须小于等于 1 万元")
        Long actualValue, // 抵扣金额，单位 分

        @Valid
        NewSeckillRequest seckill // 秒杀信息，若不是秒杀券则为 null
) {
    NewVoucherRequest {
        // 先去掉首尾空白再校验长度、入库；可选字段补默认值，库里这两列是 NOT NULL
        title = title == null ? null : title.strip();
        subTitle = subTitle == null ? "" : subTitle.strip();
        rules = rules == null ? "" : rules.strip();
    }
}
