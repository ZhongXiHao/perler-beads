package com.cshlands.perler_beads.api.post;

import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
interface CommentMapper {
    /** 插入一级评论（parent_id 固定为 0），自增 id 回填到 comment。 */
    @Insert("INSERT INTO comment (post_id, user_id, parent_id, content) VALUES (#{postId}, #{userId}, 0, #{content})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertComment(NewComment comment);

    /** 不过滤 deleted，由 Service 判断。SQL 在 XML 里，和列表共用列名。 */
    CommentRow selectById(@Param("commentId") long commentId);

    /** 帖子的未删除的一级评论，按 create_time、id 正序。 */
    List<CommentRow> selectByPostId(@Param("postId") long postId,
                                    @Param("offset") int offset, @Param("limit") int limit);

    /** 和 selectByPostId 同一套条件的总数。 */
    long countByPostId(@Param("postId") long postId);

    /** 软删除；影响 0 行表示不存在或已删除。权限由 Service 检查。 */
    @Update("UPDATE comment SET deleted = 1 WHERE id = #{commentId} AND deleted = 0")
    int softDelete(@Param("commentId") long commentId);

    /** 帖子的未删除的一级评论有几个不同的评论者，不含帖子作者。用于热门分数。 */
    int countCommenters(@Param("postId") long postId, @Param("postAuthorId") long postAuthorId);
}
