package com.cshlands.perler_beads.api.voucher;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

@Mapper
interface VoucherMapper {

    /** 店铺在售的券：已上架，秒杀券还没结束。秒杀券在前，新的在前。 */
    List<VoucherRow> selectOnSaleByShopId(@Param("shopId") long shopId, @Param("now") Instant now,
                                          @Param("offset") int offset, @Param("limit") int limit);

    int countOnSaleByShopId(@Param("shopId") long shopId, @Param("now") Instant now);

    @Insert("INSERT INTO voucher(shop_id, title, sub_title, rules, pay_value, actual_value, type, status) " +
            "VALUES(#{shopId}, #{title}, #{subTitle}, #{rules}, #{payValue}, #{actualValue}, #{type}, 1)")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(NewVoucher voucher);

    @Insert("INSERT INTO seckill_voucher(voucher_id, stock, begin_time, end_time) " +
            "VALUES(#{voucherId}, #{stock}, #{beginTime}, #{endTime})")
    int insertSeckill(NewSeckill seckill);
}
