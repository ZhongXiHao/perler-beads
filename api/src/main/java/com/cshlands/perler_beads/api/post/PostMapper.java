package com.cshlands.perler_beads.api.post;

import org.apache.ibatis.annotations.*;

@Mapper
interface PostMapper {

    @Insert("INSERT INTO post (user_id, type, pattern_id, shop_id, title, images, content) " +
            "VALUES (#{userId}, #{type}, #{patternId}, #{shopId}, #{title}, #{images}, #{content})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(NewPost post);

    /** 写明列名，顺序和 PostRow 一致：MyBatis 按列的位置（不是列名）传给 record 的构造器，顺序错了不报错，只会读错值。 */
    @Select("SELECT id, user_id, type, pattern_id, shop_id, title, images, content, liked, comments, deleted, create_time " +
            "FROM post WHERE id = #{postId}")
    PostRow selectById(@Param("postId") long postId);

    /** 软删除，只有作者能删；影响 0 行表示不存在、已删除或不是作者。 */
    @Update("UPDATE post SET deleted = 1 WHERE id = #{postId} AND user_id = #{userId} AND deleted = 0")
    int softDelete(@Param("postId") long postId, @Param("userId") long userId);
}
