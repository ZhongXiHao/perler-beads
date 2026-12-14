package com.cshlands.perler_beads.api.voucher;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

@Mapper
interface VoucherMapper {

    /** 店铺在售的券：已上架，秒杀券还没结束。秒杀券在前，新的在前。 */
    List<VoucherRow> selectOnSaleByShopId(@Param("shopId") long shopId, @Param("now") Instant now,
                                          @Param("offset") int offset, @Param("limit") int limit);

    int countOnSaleByShopId(@Param("shopId") long shopId, @Param("now") Instant now);
}
