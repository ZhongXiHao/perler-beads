package com.cshlands.perler_beads.api.post;

import java.util.List;

/**
 * 从收件箱读出的一页，还没有按「已删除、已取关」过滤。
 *
 * @param postIds    本页的帖子 id，按收件箱的顺序；本页全是其他类型的条目时为空，不代表没有更多
 * @param minTime    下一页的 max；0 表示没有更多
 * @param nextOffset 下一页的 offset：score 等于 minTime 的条目里已经读过几条
 */
record FeedPage(List<Long> postIds, long minTime, int nextOffset) {
}
