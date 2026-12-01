package com.cshlands.perler_beads.api.post;

import org.apache.ibatis.annotations.*;

@Mapper
interface CommentMapper {
    /** 插入一级评论（parent_id 固定为 0），自增 id 回填到 comment。 */
    @Insert("INSERT INTO comment (post_id, user_id, parent_id, content) VALUES (#{postId}, #{userId}, 0, #{content})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertComment(NewComment comment);

    /** 列的顺序和 CommentRow 一致：MyBatis 按列的位置（不是列名）传给 record 的构造器。 */
    @Select("SELECT id, user_id, content, create_time FROM comment WHERE id = #{commentId}")
    CommentRow selectById(@Param("commentId") long commentId);
}
