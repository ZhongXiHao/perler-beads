package com.cshlands.perler_beads.api.post;

/**
 * 点赞、取消点赞的结果。
 *
 * @param liked     当前用户现在是否点过赞
 * @param likeCount 帖子当前的点赞数
 */
record LikedVO(boolean liked, Integer likeCount) {
}
