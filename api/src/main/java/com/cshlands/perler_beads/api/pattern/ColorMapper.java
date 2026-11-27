package com.cshlands.perler_beads.api.pattern;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
interface ColorMapper {
    List<ColorVO> selectByBrand(@Param("brand") String brand, @Param("series") Integer series);
}
