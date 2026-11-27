package com.cshlands.perler_beads.api.pattern;

import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
interface PatternMapper {
    @Insert("INSERT INTO pattern (user_id, title, width, height, bead_size, brand, style, bead_count, color_count) " +
            "VALUES (#{userId}, #{title}, #{width}, #{height}, #{beadSize}, #{brand}, #{style}, #{beadCount}, #{colorCount})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(NewPattern pattern);


    int insertColors(@Param("patternId") Long patternId, @Param("colors") List<PatternColor> colors);

    int insertData(@Param("patternId") Long patternId,
                   @Param("palette") String paletteJson,
                   @Param("grid") byte[] grid);

    @Select("SELECT * FROM pattern WHERE id = #{id}")
    PatternRow selectPatternById(@Param("id") Long id);

    @Select("SELECT * FROM pattern_data WHERE pattern_id = #{id}")
    PatternDataRow selectPatternDataById(@Param("id") Long id);

    @Select("SELECT * FROM pattern_color WHERE pattern_id = #{id}")
    List<PatternColorRow> selectPatternColorsById(@Param("id") Long id);
}
