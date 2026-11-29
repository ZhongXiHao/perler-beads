package com.cshlands.perler_beads.api.shop;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
interface ShopMapper {

    /** 只查卡片需要的三列，列的顺序和 ShopBriefVO 的构造器参数一致。 */
    List<ShopBriefVO> selectBriefByIds(@Param("shopIds") List<Long> shopIds);
}
