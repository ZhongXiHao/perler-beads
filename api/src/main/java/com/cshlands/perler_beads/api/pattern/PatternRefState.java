package com.cshlands.perler_beads.api.pattern;

/**
 * 帖子里引用的图纸对当前访问者的状态。只出现在 JSON 里，不存库，所以不实现 CodeEnum。
 */
public enum PatternRefState {
    /** 当前访问者能看到这张图纸 */
    VISIBLE,
    /** 图纸未删除，但当前访问者看不到（被作者撤回成草稿、平台下架），前端显示「图纸暂不可见」 */
    HIDDEN,
    /** 图纸已软删除，前端显示「图纸已删除」 */
    DELETED
}
