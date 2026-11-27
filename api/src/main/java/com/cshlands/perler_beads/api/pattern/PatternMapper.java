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

    /**
     * 乐观锁更新图纸元数据，不改 status。
     * <p>
     * WHERE 带上请求里的旧版本号，SET 把版本号加 1：版本号已被别人改过时匹配不到行，返回 0。
     * version + 1 也保证每次保存都一定改动这一行，内容完全没变时 update_time 照样刷新。
     */
    @Update("UPDATE pattern SET title = #{pattern.title}, width = #{pattern.width}, height = #{pattern.height}, " +
            "bead_size = #{pattern.beadSize}, brand = #{pattern.brand}, style = #{pattern.style}, " +
            "bead_count = #{pattern.beadCount}, color_count = #{pattern.colorCount}, version = version + 1 " +
            "WHERE id = #{id} AND user_id = #{pattern.userId} AND version = #{pattern.version} AND deleted = 0")
    int updatePattern(@Param("id") Long id, @Param("pattern") UpdatePattern pattern);

    @Update("UPDATE pattern_data SET palette = #{palette}, grid = #{grid} WHERE pattern_id = #{id}")
    int updatePatternData(@Param("id") Long id,
                          @Param("palette") String paletteJson,
                          @Param("grid") byte[] grid);

    @Delete("DELETE FROM pattern_color WHERE pattern_id = #{patternId}")
    int deletePatternColors(@Param("patternId") Long patternId);
}
