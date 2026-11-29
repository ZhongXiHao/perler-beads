package com.cshlands.perler_beads.api.post;

import org.apache.ibatis.annotations.*;

@Mapper
interface PostMapper {

    @Insert("INSERT INTO post (user_id, type, pattern_id, shop_id, title, images, content) " +
            "VALUES (#{userId}, #{type}, #{patternId}, #{shopId}, #{title}, #{images}, #{content})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(NewPost post);

    @Select("SELECT * FROM post WHERE id = #{postId}")
    PostRow selectById(@Param("postId") long postId);
}
