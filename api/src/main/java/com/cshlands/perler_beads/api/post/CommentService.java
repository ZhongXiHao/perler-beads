package com.cshlands.perler_beads.api.post;

import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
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

    /**
     * 发表一级评论。先更新计数再插入：UPDATE 带 deleted = 0，帖子不存在或已删除时影响 0 行，还没插入就返回 404；
     * 它也锁住了帖子这一行，删帖要等这个事务提交。插入失败时计数一起回滚。
     */
    @Transactional
    CommentVO create(long postId, NewCommentRequest request) {
        long userId = UserHolder.require().id();
        if (postMapper.incrementCommentCount(postId) == 0) {
            throw new BizException(PostErrorCode.POST_NOT_FOUND);
        }
        NewComment comment = NewComment.fromRequest(postId, userId, request);
        commentMapper.insertComment(comment);
        // TODO: 事务提交后重新计算热门分数（afterCommit）
        return toVOs(List.of(commentMapper.selectById(comment.getId()))).getFirst();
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
