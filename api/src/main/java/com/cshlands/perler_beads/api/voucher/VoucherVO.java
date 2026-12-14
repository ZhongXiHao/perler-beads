package com.cshlands.perler_beads.api.voucher;

record VoucherVO(
        Long id,
        Long shopId,
        String title,
        String subTitle,
        String rules,
        long payValue, // 售价，单位 分
        long actualValue, // 抵扣金额，单位 分
        VoucherType type,
        SeckillVO seckill // 秒杀信息，若不是秒杀券则为 null
) {
    static VoucherVO from(VoucherRow row) {
        return new VoucherVO(
                row.id(),
                row.shopId(),
                row.title(),
                row.subTitle(),
                row.rules(),
                row.payValue(),
                row.actualValue(),
                row.type(),
                row.type() == VoucherType.SECKILL ? new SeckillVO(row.stock(), row.beginTime(), row.endTime()) : null
        );
    }

    static VoucherVO from(NewVoucher voucher, NewSeckill seckill) {
        return new VoucherVO(
                voucher.getId(),
                voucher.getShopId(),
                voucher.getTitle(),
                voucher.getSubTitle(),
                voucher.getRules(),
                voucher.getPayValue(),
                voucher.getActualValue(),
                voucher.getType(),
                seckill != null ? new SeckillVO(seckill.getStock(), seckill.getBeginTime(), seckill.getEndTime()) : null
        );
    }
}
