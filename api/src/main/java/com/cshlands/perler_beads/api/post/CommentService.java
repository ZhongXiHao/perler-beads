package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import com.cshlands.perler_beads.api.common.transaction.AfterCommit;
import com.cshlands.perler_beads.api.user.UserService;
import com.cshlands.perler_beads.api.user.UserVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
class CommentService {
    private final UserService userService;
    private final PostMapper postMapper;
    private final CommentMapper commentMapper;
    private final PostService postService;
    private final PostHotRank postHotRank;

    /**
     * 发表一级评论。先更新计数再插入：UPDATE 带 deleted = 0，帖子不存在或已删除时影响 0 行，还没插入就返回 404；
     * 它也锁住了帖子这一行，删帖要等这个事务提交。插入失败时计数一起回滚。事务提交后重新计算热门分数。
     */
    @Transactional
    CommentVO create(long postId, NewCommentRequest request) {
        long userId = UserHolder.require().id();
        if (postMapper.incrementCommentCount(postId) == 0) {
            throw new BizException(PostErrorCode.POST_NOT_FOUND);
        }
        NewComment comment = NewComment.fromRequest(postId, userId, request);
        commentMapper.insertComment(comment);
        AfterCommit.run("更新帖子 " + postId + " 的热门分数", () -> postHotRank.addOrUpdatePostScore(postId));
        return toVOs(List.of(commentMapper.selectById(comment.getId()))).getFirst();
    }

    /** 帖子的评论列表，按时间正序。帖子删除后评论行还在，所以要先检查帖子。 */
    PageResult<CommentVO> list(long postId, PageQuery query) {
        postService.requirePost(postId);
        List<CommentRow> rows = commentMapper.selectByPostId(postId, query.offset(), query.size());
        return new PageResult<>(toVOs(rows), commentMapper.countByPostId(postId));
    }

    /**
     * 软删除评论，并把帖子的评论数减 1，两步在同一个事务里。评论作者和帖子作者都能删（帖子作者可以清理自己帖子下的评论）。
     * <p>
     * 先查再改：权限只取决于评论作者、所属帖子、帖子作者，它们都不会变。会变的 deleted 写在 UPDATE 的条件里，
     * 并发的重复删除只有一个影响 1 行，计数不会减两次；开头检查 deleted 只是为了先返回 404，不返回 403。
     * 事务提交后重新计算热门分数。
     */
    @Transactional
    void delete(long commentId) {
        long userId = UserHolder.require().id();

        CommentRow comment = commentMapper.selectById(commentId);
        if (comment == null || comment.deleted() != 0) {
            throw new BizException(PostErrorCode.COMMENT_NOT_FOUND);
        }
        // 帖子删除后评论行还在，但已经看不到了，当作评论不存在。不用 requirePost：它抛的是 POST_NOT_FOUND
        PostRow post = postMapper.selectById(comment.postId());
        if (post == null || post.deleted() != 0) {
            throw new BizException(PostErrorCode.COMMENT_NOT_FOUND);
        }

        // 既不是评论作者，也不是帖子作者
        if (userId != comment.userId() && userId != post.userId()) {
            throw new BizException(PostErrorCode.COMMENT_FORBIDDEN);
        }

        if (commentMapper.softDelete(commentId) == 0) {
            throw new BizException(PostErrorCode.COMMENT_NOT_FOUND);
        }
        postMapper.decrementCommentCount(comment.postId());
        AfterCommit.run("更新帖子 " + comment.postId() + " 的热门分数",
                () -> postHotRank.addOrUpdatePostScore(comment.postId()));
    }

    /** 批量补全评论作者，只查一次，保持 rows 的顺序。用户不删除，查不到说明数据坏了，抛异常返回 500。 */
    private List<CommentVO> toVOs(List<CommentRow> rows) {
        Map<Long, UserVO> authors = userService.getBriefByIds(rows.stream().map(CommentRow::userId).toList());
        return rows.stream().map(row -> {
            UserVO author = authors.get(row.userId());
            if (author == null) {
                throw new IllegalStateException("评论 " + row.id() + " 的作者不存在，id=" + row.userId());
            }
            return CommentVO.fromRow(row, author);
        }).toList();
    }
}
