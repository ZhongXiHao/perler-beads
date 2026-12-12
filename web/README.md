# 拼豆社区前端

Vite + Vue 3 + TypeScript（`<script setup>`）+ Vue Router + Pinia + axios + Element Plus。以电脑为主，浏览类页面兼容手机。

## 运行

先启动后端（`api/`，监听 8080）和 `docker compose up -d`，然后：

```bash
npm install
npm run dev      # http://localhost:5173，/api 代理到 http://localhost:8080
npm run build    # vue-tsc 类型检查 + 打包
```

开发阶段验证码打在后端日志里（`[开发] 登录验证码`），也可以 `docker exec perler-beads-redis redis-cli get login:code:{phone}`。

## 目录

| 路径 | 说明 |
| --- | --- |
| `src/types/api.ts` | 所有接口的数据类型，和后端 record 一一对应 |
| `src/api/http.ts` | axios 实例：自动带 Bearer token；错误统一转成 `ApiError`（`status`、`code`、`detail`、`errors`）；默认弹出 `detail`，`quiet` 可以按 `code` 关掉提示由调用方处理；401 清 token 并跳登录页 |
| `src/api/*.ts` | 按模块封装的接口函数 |
| `src/utils/grid.ts` | grid / palette 纯函数：Base64 编解码、压缩 palette、改尺寸、油漆桶、Bresenham 连线 |
| `src/components/PatternCanvas.vue` | Canvas 2D 画布，详情页和编辑器共用 |
| `src/views/EditorView.vue` | 编辑器，路由 `/editor`（新建）和 `/editor/:id`（编辑）共用一条，首次保存后换 URL 不会重新挂载 |

## 页面

| 路由 | 页面 | 登录 |
| --- | --- | --- |
| `/login` | 手机号 + 验证码登录 | 否 |
| `/posts` | 社区：最新（按类型、作者筛选）/ 热门 / 关注（`?tab=feed`，未登录时显示登录引导） | 否 |
| `/posts/:id` | 帖子详情：图片预览、图纸卡片、点赞、评论 | 否 |
| `/posts/new` | 发帖：逐张上传图片、选图纸、填店铺 id | 是 |
| `/users/:id` | 用户主页：资料、关注按钮，`?tab=` 切换帖子 / 关注 / 粉丝 / 共同关注（登录后看别人时才有） | 否 |
| `/patterns` | 图纸广场（公开列表） | 否 |
| `/patterns/:id` | 图纸详情：画布、用色统计、采购清单 | 否 |
| `/mine` | 我的图纸：按状态筛选、发布、撤回、删除 | 是 |
| `/editor`、`/editor/:id` | 编辑器 | 是 |

## 帖子

- **图片两步走**：选中后逐张 `POST /uploads/images`（multipart，字段 `file`），拿到 `url` 再放进发帖的 `images`。本地先挡掉超过 5MB 和非 JPG / PNG / WebP 的文件；后端的 413 没有 `code`，`http.ts` 按状态码给中文提示，`UPLOAD_FILE_INVALID` 显示后端的 `detail`。上传失败的图可以重试或移除。
- **类型规则**在 `utils/postType.ts`，和后端 `PostType` 一一对应，前端先校验。「发布图纸」选了自己的草稿时，发帖前先确认并调 `POST /patterns/{id}/publish`。
- **图纸卡片按 `state` 显示**：`VISIBLE` 显示卡片，`HIDDEN` 显示「图纸暂不可见」，`DELETED` 显示「图纸已删除」，不按有没有 `title` 判断。
- **点赞**按当前 `liked` 调 `PUT` 或 `DELETE`，以响应里的 `likeCount` 为准。
- **评论**按时间正序（楼层），「加载更多」追加；评论作者和帖子作者能删。
- **店铺**：后端还没有店铺列表接口，探店打卡先手填店铺 id。

## 关注与 Feed

- **关注按钮** `FollowButton.vue`：按当前 `followed` 调 `PUT` 或 `DELETE`，以响应里的 `followed`、`fanCount` 为准；是自己时不显示，未登录点击跳登录页。`followed` 是「当前访问者是否关注了这个人」，不是对方是否关注了我。
- **列表里取关后这一行先留着**，点错了能马上关注回来，刷新后才消失（和「我的收藏」一样）。
- **Feed 滚动分页** `FollowFeed.vue`：
  - 第一页不传 `max`、`offset`；下一页把上一页的 `minTime` 作为 `max`、`offset` 原样带上。
  - 只有 `minTime === 0` 才是没有更多。`items` 为空可能只是这一页全被过滤了（已删除、已取关），会接着取下一页，直到有新帖子或者到底。
  - 按帖子 id 去重；加载中不重复请求；刷新时旧请求的结果作废；失败后停下来，由用户点「重试」。
  - `IntersectionObserver` 只在进出视口时触发，所以每次加载完重新观察一次，一页不够一屏高时也能接着加载。
- **作者链接**都指向 `/users/:id`。图纸卡片里有作者链接，而 `<a>` 不能嵌套，所以只有标题是链接，用 `::after` 铺满整张卡片。
- **同名路由参数**：`/posts/:id`、`/patterns/:id`、`/users/:id` 的参数都叫 `id`，离开页面时 `route.params.id` 先变、组件后卸载，所以监听 `id` 的地方要先判断 `route.name`，否则会拿用户 id 去请求帖子。

## 编辑器的 palette 策略

格子值 `0` 是空格子，`v ≥ 1` 对应 `palette[v - 1]`，和后端存储格式完全一致。

- **选色时追加**：在色卡里选中 palette 里没有的颜色，立即追加到末尾，已有颜色的下标不变，所以画过的格子不用改。
- **满 255 色时先自动清理**：先移除没用到的颜色（重新映射格子值）再追加；清理后仍是 255 色才提示用户。
- **保存时压缩**：去掉没用到的颜色并重新映射格子值，剩下的颜色保持原来的相对顺序。保存成功后以服务器返回的 palette 和 grid 为准。所以「本图用色」里虚线显示的未使用颜色保存后会消失。
- **空图纸**：后端要求 palette 有 1~255 个颜色，空图纸保存时保留当前颜色。
- **保存期间继续画**：响应回来时如果本地又改过，只更新 id / version / 状态，不覆盖本地内容，再和新基准对比决定是否未保存。

## 是否有修改：和基准快照对比

加载和保存成功后，把服务器上的内容（标题、宽高、豆子尺寸、palette id、grid）记成基准；新建时基准是空白的初始状态。「未保存」标记在每笔画完、撤销 / 重做、改尺寸、改标题时和基准对比：

- 比较的是**每格的色号 id**，不是下标，所以 palette 顺序不同或多了没用到的颜色都不算修改。
- 撤销回原样后「未保存」自动消失，离开页面也不会再弹确认。
- 已有图纸内容和基准一样时，保存不发请求，提示「没有修改」，`version` 不会白白加 1，另一个窗口也不会因此误报冲突。
- 最大 256 × 256，逐格比较不到 1ms。

## 画布渲染

grid 按「1 格 = 1 像素」写进离屏 canvas 的 `ImageData`，再 `drawImage` 放大（关闭平滑），256 × 256 每帧也只是一次 `putImageData` 加一次 `drawImage`。网格线（每 10 格一条粗线）和色号只画可见范围；格子大于 16px 才显示色号，深色豆子（`isDark`）用白字。空格子画浅色棋盘格，和白色豆子区分。

## 还没做

- 从 Feed 点进帖子再返回，会从第一页重新加载，不保留滚动位置。
- 用户主页不显示图纸：公开图纸列表还不支持按作者筛选。
- 缩略图：后端第一期 `thumbnailUrl` 为空，列表显示钉板样式的占位图。
- 编辑器在手机上不可用（只保证浏览类页面）；画布不支持双指缩放，用右下角按钮缩放。
- Element Plus 整体引入，打包出来的主 chunk 约 1MB（gzip 后约 360KB），会有体积警告；之后可以改成按需引入。
