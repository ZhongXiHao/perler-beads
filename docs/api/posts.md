# 帖子

图片上传、帖子、点赞、评论和热门帖子榜。关注 Feed 见 [用户与关注](users.md#get-postsfeed)。通用约定见 [接口文档](README.md)。

## 数据约定

### 帖子类型

| `type` | 含义 | `patternId` | `shopId` | `images` |
| --- | --- | --- | --- | --- |
| `PATTERN_SHARE` | 发布图纸 | **必填**，只能是自己的、已发布的图纸 | 不能传 | 0~9 张 |
| `SHOWCASE` | 晒成品 | 可选，可以是别人的图纸，必须已发布 | 不能传 | **1~9 张** |
| `SHOP_VISIT` | 探店打卡 | 可选，规则同晒成品 | **必填** | 0~9 张 |

- 「发布图纸」引用自己的草稿时报错，前端要先调 `POST /patterns/{id}/publish`。
- 帖子发出后不能修改。

### 帖子里的图纸

`pattern` 字段是图纸卡片，按**当前访问者**能不能看到这张图纸，用 `state` 告诉前端显示什么：

| `state` | 什么时候 | 前端显示 | 其他字段 |
| --- | --- | --- | --- |
| `VISIBLE` | 能看到 | 图纸卡片 | 有 |
| `HIDDEN` | 图纸被作者撤回或平台下架 | 「图纸暂不可见」 | 只有 `id` |
| `DELETED` | 图纸已删除 | 「图纸已删除」 | 只有 `id` |

```json
"pattern": { "id": 12, "state": "VISIBLE", "title": "小爱心", "width": 3, "height": 2, "beadCount": 5, "colorCount": 2, "thumbnailUrl": "" }
```

```json
"pattern": { "id": 12, "state": "HIDDEN" }
```

没有关联图纸时 `pattern` 为 `null`。

### 帖子里的店铺

```json
"shop": { "id": 1, "name": "豆趣拼豆体验馆（五角场店）", "area": "五角场" }
```

没有关联店铺时为 `null`。

### 图片

`images` 是 URL 数组，最多 9 张，不能重复，**只接受 `POST /uploads/images` 返回的地址**，不接受外链。

## 图片上传

### POST /uploads/images

`multipart/form-data`，字段名 `file`，一次一张。

- 不超过 5MB，超过时返回 413（没有 `code`）。
- 只接受 JPEG、PNG、WebP，**按文件头判断**，不看扩展名和 `Content-Type`。不接受 SVG，因为它可以带脚本。
- 文件名由后端生成，扩展名按实际格式决定。

响应 201：

```json
{ "url": "/api/uploads/2026/11/3f2a9c1e0b7d4e8a9c6b5d4e3f2a1b0c.jpg" }
```

返回的地址可以直接放进 `<img src>`，也用于发帖和店铺资料的 `images`。

## 帖子

### POST /posts

```json
{
  "type": "SHOWCASE",
  "title": "照着小爱心拼完了",
  "content": "熨了两遍，边角有点翘。",
  "images": ["/api/uploads/2026/11/3f2a9c1e0b7d4e8a9c6b5d4e3f2a1b0c.jpg"],
  "patternId": 12,
  "shopId": null
}
```

| 字段 | 规则 |
| --- | --- |
| `type` | 必填 |
| `title` | 必填，1~64 字 |
| `content` | 可选，最多 2048 字 |
| `images`、`patternId`、`shopId` | 见「帖子类型」 |

响应 201，body 同帖子详情，`Location` 是新帖子的地址。发帖成功后会推送到粉丝的关注 Feed。

| 情况 | 返回 |
| --- | --- |
| 字段格式不对 | 400 `BAD_REQUEST` |
| 不符合帖子类型的规则（该传的没传、不该传的传了、晒成品没有图片） | 400 `POST_FIELDS_INVALID` |
| 图片地址不是本站上传的、有重复 | 400 `POST_IMAGES_INVALID` |
| 图纸不存在、看不到、未发布，或「发布图纸」用了别人的图纸 | 400 `POST_PATTERN_INVALID` |
| 店铺不存在 | 400 `POST_SHOP_INVALID` |

### GET /posts/{id}

公开。未删除的帖子所有人可见。

```json
{
  "id": 5,
  "type": "SHOWCASE",
  "title": "照着小爱心拼完了",
  "content": "熨了两遍，边角有点翘。",
  "images": ["/api/uploads/2026/11/3f2a9c1e0b7d4e8a9c6b5d4e3f2a1b0c.jpg"],
  "author": { "id": 2, "nickName": "像素画师", "icon": "" },
  "pattern": { "id": 12, "state": "VISIBLE", "title": "小爱心", "width": 3, "height": 2, "beadCount": 5, "colorCount": 2, "thumbnailUrl": "" },
  "shop": null,
  "likeCount": 3,
  "commentCount": 1,
  "liked": false,
  "createTime": "2026-11-29T08:30:00Z"
}
```

`liked` 是当前用户是否点过赞，未登录为 `false`。点赞用户和评论走单独的接口。

### DELETE /posts/{id}

软删除，只有作者能删。响应 204。

- 不存在或已删除：404 `POST_NOT_FOUND`，重复删除也是 404。
- 不是作者：403 `POST_FORBIDDEN`。

### GET /posts

公开。最新的帖子在前，页码分页，每一项同帖子详情。

| 参数 | 说明 |
| --- | --- |
| `type` | 可选，只看某种类型 |
| `authorId` | 可选，只看某个用户的帖子，用户主页用 |

### GET /posts/hot

公开。热门帖子榜，页码分页，格式同 `GET /posts`。

```
热度 = 点赞数 + 2 × 评论人数（不含帖子作者）
分数 = log10(热度 + 1) + 发帖时间（秒） / 45000
```

- 评论按**人数**算、不含作者：一个人可以发很多条评论，按条数算最容易刷。
- 新帖子热度为 0，分数就是发帖时间，比旧帖子高，有机会被看到；热度每涨 10 倍，相当于晚发 12.5 小时。
- 分数不随时间变化，不需要定时任务重算；只在点赞、评论变化时更新。榜单只保留前 1000 名。

## 点赞

### PUT /posts/{id}/like

点赞，没有请求体。**幂等**：已经点过也返回 200，计数不变。

```json
{ "liked": true, "likeCount": 4 }
```

帖子不存在或已删除：404 `POST_NOT_FOUND`。

### DELETE /posts/{id}/like

取消点赞，没有请求体。**幂等**。

```json
{ "liked": false, "likeCount": 3 }
```

### GET /posts/{id}/likes

公开。**最早**点赞的 5 个人，按点赞时间正序。

```json
[
  { "id": 1, "nickName": "拼豆小白", "icon": "" },
  { "id": 3, "nickName": "豆豆收藏家", "icon": "" }
]
```

## 评论

目前只有一级评论。

### POST /posts/{id}/comments

```json
{ "content": "配色好看！" }
```

`content` 必填，去掉首尾空白后 1~512 字。帖子不存在或已删除时 404 `POST_NOT_FOUND`。

响应 201，body 是这条评论：

```json
{
  "id": 1,
  "content": "配色好看！",
  "author": { "id": 1, "nickName": "拼豆小白", "icon": "" },
  "createTime": "2026-11-29T08:31:00Z"
}
```

### GET /posts/{id}/comments

公开。按时间正序（像楼层），页码分页，每一项格式同上。

### DELETE /comments/{id}

评论作者和帖子作者都能删。响应 204。

- 评论不存在、已删除，或所在帖子已删除：404 `COMMENT_NOT_FOUND`。
- 没有权限：403 `COMMENT_FORBIDDEN`。

## 错误码

| code | 状态码 | 场景 |
| --- | --- | --- |
| `POST_NOT_FOUND` | 404 | 帖子不存在或已删除 |
| `POST_FORBIDDEN` | 403 | 删除别人的帖子 |
| `POST_FIELDS_INVALID` | 400 | 不符合帖子类型的字段规则 |
| `POST_PATTERN_INVALID` | 400 | 引用的图纸不存在、看不到、未发布；或「发布图纸」引用了别人的图纸 |
| `POST_SHOP_INVALID` | 400 | 引用的店铺不存在 |
| `POST_IMAGES_INVALID` | 400 | 图片地址不是本站上传的、有重复 |
| `COMMENT_NOT_FOUND` | 404 | 评论不存在、已删除，或所在帖子已删除 |
| `COMMENT_FORBIDDEN` | 403 | 删除没有权限的评论 |
| `UPLOAD_FILE_INVALID` | 400 | 没有文件，或不是 JPEG / PNG / WebP |
