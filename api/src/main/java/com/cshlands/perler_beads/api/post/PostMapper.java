package com.cshlands.perler_beads.api.post;

import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
interface PostMapper {

    @Insert("INSERT INTO post (user_id, type, pattern_id, shop_id, title, images, content) " +
            "VALUES (#{userId}, #{type}, #{patternId}, #{shopId}, #{title}, #{images}, #{content})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(NewPost post);

    /** 不过滤 deleted，由 Service 判断。SQL 在 XML 里，和列表共用列名。 */
    PostRow selectById(@Param("postId") long postId);

    /** 软删除，只有作者能删；影响 0 行表示不存在、已删除或不是作者。 */
    @Update("UPDATE post SET deleted = 1 WHERE id = #{postId} AND user_id = #{userId} AND deleted = 0")
    int softDelete(@Param("postId") long postId, @Param("userId") long userId);

    /** 未删除的帖子，按 id 倒序；userId、type 为 null 时不按它筛选。 */
    List<PostRow> selectByUserIdAndType(@Param("userId") Long userId, @Param("type") PostType type,
                                        @Param("offset") int offset, @Param("limit") int limit);

    /** 和 selectByUserIdAndType 同一套条件的总数。 */
    long countByUserIdAndType(@Param("userId") Long userId, @Param("type") PostType type);
}
