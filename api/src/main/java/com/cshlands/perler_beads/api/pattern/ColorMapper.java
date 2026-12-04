package com.cshlands.perler_beads.api.pattern;

import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
interface ColorMapper {
    /** 整张色卡，按 brand、sort、id 排序。只在 ColorService 启动加载时调用一次。 */
    List<ColorRow> selectAll();
}
