package com.cshlands.perler_beads.api.pattern;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
interface ColorMapper {
    List<ColorVO> selectByBrand(@Param("brand") String brand, @Param("series") Integer series);

    /** 返回顺序不保证，调用方要按需要自己排列。 */
    List<ColorVO> selectByIds(@Param("colorIds") List<Integer> colorIds);
}
