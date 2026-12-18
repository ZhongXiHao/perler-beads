# 图纸

色卡、图纸的增删改查、发布与撤回、用色统计、收藏和热门图纸榜。通用约定见 [接口文档](README.md)。

## 数据约定

### palette 与 grid

一张图纸由调色板 `palette` 和格子数组 `grid` 组成，参考图片的索引色格式：

- **palette**：本图用到的色号，是 `bead_color.id` 的数组，1~255 个，不能重复，必须都属于图纸的 `brand`。
- **grid**：`width × height` 个格子，行优先展开，第 `(x, y)` 格的下标是 `y * width + x`，每格 1 字节。
- **格子的值**：`0` 是空格子；`v ≥ 1` 表示颜色 `palette[v - 1]`，所以最多 255 色。
- **传输**：grid 在 JSON 里是 **Base64 字符串**，前端解码成 `Uint8Array`。

例如 3 × 2 的图纸，`palette` 是 `[142, 190]`，grid 解码后是 `[1, 0, 1, 2, 2, 2]`：第一行「红 空 红」，第二行三格都是 190 号色。

### 尺寸

`width`、`height` 都是 1~256，grid 最大 64KB。

### 枚举

| 字段 | 取值 |
| --- | --- |
| `beadSize` | `MINI`（2.6mm）、`STANDARD`（5mm），默认 `STANDARD` |
| `style` | 目前只有 `UNCATEGORIZED`，默认它 |
| `status` | `DRAFT` 草稿、`PUBLISHED` 已发布、`OFF_SHELF` 平台下架 |

### 状态流转

```
              publish
     DRAFT ─────────────→ PUBLISHED
       ↑                      │
       └──────────────────────┘
          unpublish（作者撤回）

     PUBLISHED ──→ OFF_SHELF（平台下架，目前没有入口）
```

| 当前状态 | `publish` | `unpublish` | `PUT` 保存内容 |
| --- | --- | --- | --- |
| `DRAFT` | → `PUBLISHED`；空图纸 409 `PATTERN_EMPTY` | 200，不变 | 可以，可以保存成空图纸 |
| `PUBLISHED` | 200，不变 | → `DRAFT` | 可以，不能保存成空图纸（409 `PATTERN_EMPTY`） |
| `OFF_SHELF` | 409 `PATTERN_STATUS_INVALID` | 409 `PATTERN_STATUS_INVALID` | 可以 |

- **改内容和改状态分开**：`PUT` 只保存内容，状态只能通过 `publish`、`unpublish` 改。
- 空图纸指没有任何豆子（`beadCount = 0`）。
- 发布、撤回不改 `version`，不会让另一个窗口的保存失败。

### 可见性和写权限

- 已发布的图纸所有人可见；草稿和平台下架的只有作者可见；已删除的所有人都看不到。
- **看不到的图纸一律返回 404** `PATTERN_NOT_FOUND`，不暴露它的存在。
- 保存、发布、撤回、删除只有作者能做。对别人**已发布**的图纸做这些操作返回 403 `PATTERN_FORBIDDEN`，对别人的草稿返回 404。

### 计数

| 字段 | 含义 |
| --- | --- |
| `favorites` | 收藏数 |
| `refCount` | 被引用数：有多少个帖子关联了这张图纸 |
| `favorited` | 当前用户是否收藏过；未登录为 `false` |

## 色卡

### GET /bead-colors

公开。

| 参数 | 必填 | 说明 |
| --- | --- | --- |
| `brand` | 是 | 品牌，如 `MARD`，区分大小写 |
| `series` | 否 | `1` 只返回基础系列；不传返回全部 |

响应 200，按色卡顺序排列：

```json
[
  { "id": 1, "code": "A1", "hex": "#FAF4C8", "isDark": false, "series": 1 },
  { "id": 2, "code": "A2", "hex": "#FFFFD5", "isDark": false, "series": 1 }
]
```

品牌或系列不存在时返回 `[]`。`isDark` 表示是否是深色。

## 图纸

### POST /patterns

新建图纸，状态是 `DRAFT`。

```json
{
  "title": "小爱心",
  "width": 3,
  "height": 2,
  "beadSize": "STANDARD",
  "brand": "MARD",
  "style": "UNCATEGORIZED",
  "palette": [142, 190],
  "grid": "AQABAgIC"
}
```

| 字段 | 规则 |
| --- | --- |
| `title` | 必填，最多 64 字 |
| `width`、`height` | 必填，1~256 |
| `beadSize`、`style` | 可选 |
| `brand` | 必填，最多 32 字 |
| `palette` | 必填，见「palette 与 grid」 |
| `grid` | 必填，Base64；解码后长度等于 `width × height`，每个值不超过 `palette` 的长度 |

响应 201，body 同图纸详情，`Location` 是新图纸的地址。

错误：字段格式 400 `BAD_REQUEST`；grid 不合法 400 `PATTERN_GRID_INVALID`；palette 不合法 400 `PATTERN_PALETTE_INVALID`。

### GET /patterns/{id}

公开，可见性见上。

```json
{
  "id": 12,
  "title": "小爱心",
  "width": 3,
  "height": 2,
  "beadSize": "STANDARD",
  "brand": "MARD",
  "style": "UNCATEGORIZED",
  "status": "PUBLISHED",
  "version": 0,
  "beadCount": 5,
  "colorCount": 2,
  "favorites": 0,
  "refCount": 0,
  "favorited": false,
  "thumbnailUrl": "",
  "author": { "id": 1, "nickName": "拼豆小白", "icon": "" },
  "palette": [
    { "id": 142, "code": "F5", "hex": "#E7002F", "isDark": true },
    { "id": 190, "code": "H7", "hex": "#000000", "isDark": true }
  ],
  "grid": "AQABAgIC",
  "publishTime": "2026-11-28T09:30:00Z",
  "createTime": "2026-11-25T14:05:57Z",
  "updateTime": "2026-11-25T14:05:57Z"
}
```

- `palette` 展开成色号详情，顺序和保存时一致，前端用 `palette[v - 1]` 取颜色。
- `publishTime` 是首次发布时间，从没发布过的草稿为 `null`；撤回再发布不变。
- `favorites`、`refCount` 有短时间缓存，**最多晚 1 分钟**。收藏接口返回的计数是实时的，收藏后用那个数更新显示。
- `thumbnailUrl` 暂时为空字符串，前端显示占位图。

### PUT /patterns/{id}

整张保存内容。请求体同新建，另加必填的 `version`（上次读到的版本号），用于防止两个窗口同时编辑互相覆盖。

```json
{ "title": "小爱心（改）", "width": 3, "height": 2, "brand": "MARD", "palette": [142, 190], "grid": "AQABAgIC", "version": 0 }
```

- 不改状态；尺寸可以改。
- 已发布的图纸也能改，引用它的帖子不受影响。

响应 200，body 同图纸详情，`version` 加 1。

| 情况 | 返回 |
| --- | --- |
| 版本号不一致 | 409 `PATTERN_VERSION_CONFLICT`，前端提示刷新后重试 |
| 已发布的图纸保存成空图纸 | 409 `PATTERN_EMPTY`，先撤回 |
| 不是作者 | 见「可见性和写权限」 |

### POST /patterns/{id}/publish

发布，没有请求体。已经发布时返回 200（幂等）。规则见「状态流转」。响应 200，body 同图纸详情。

### POST /patterns/{id}/unpublish

作者撤回成草稿，没有请求体。已经是草稿时返回 200（幂等）。撤回后只有作者能看到，引用它的帖子里显示「图纸暂不可见」；收藏记录保留。响应 200，body 同图纸详情。

### DELETE /patterns/{id}

软删除，只有作者能删，任何状态都能删。响应 204。

- 删除后对所有人都是 404，重复删除也是 404。前端可以把删除返回的 404 当作「已删除」。
- 引用它的帖子显示「图纸已删除」。

### GET /patterns/{id}/colors

公开，可见性同详情。用色统计和采购清单：

```json
{
  "beadCount": 5,
  "items": [
    { "colorId": 190, "code": "H7", "hex": "#000000", "count": 3, "purchase": 4 },
    { "colorId": 142, "code": "F5", "hex": "#E7002F", "count": 2, "purchase": 3 }
  ]
}
```

- 只列实际用到的颜色，按 `count` 倒序。
- `purchase` 是建议采购量，多备 5%：`ceil(count × 1.05)`。

## 列表

### GET /patterns/mine

我的图纸，含草稿和平台下架，按修改时间倒序，页码分页。

| 参数 | 说明 |
| --- | --- |
| `status` | 可选，只看某个状态 |

```json
{
  "items": [
    {
      "id": 12,
      "title": "小爱心",
      "width": 3,
      "height": 2,
      "beadCount": 5,
      "colorCount": 2,
      "favorites": 0,
      "refCount": 0,
      "status": "DRAFT",
      "thumbnailUrl": "",
      "updateTime": "2026-11-25T14:05:57Z"
    }
  ],
  "total": 1
}
```

### GET /patterns

公开。已发布的图纸，按首次发布时间倒序，页码分页。

```json
{
  "items": [
    {
      "id": 12,
      "title": "小爱心",
      "width": 3,
      "height": 2,
      "beadCount": 5,
      "colorCount": 2,
      "favorites": 0,
      "refCount": 0,
      "thumbnailUrl": "",
      "publishTime": "2026-11-28T09:30:00Z",
      "createTime": "2026-11-25T14:05:57Z",
      "updateTime": "2026-11-25T14:05:57Z",
      "author": { "id": 1, "nickName": "拼豆小白", "icon": "" },
      "favorited": false
    }
  ],
  "total": 1
}
```

按首次发布时间而不是创建时间排序：图纸常常先当草稿画几天再发布。撤回再发布不会把图纸顶到最前面。

### GET /patterns/hot

公开。热门图纸榜，页码分页，格式同 `GET /patterns`。

```
热度 = 收藏数 + 2 × 被引用数
分数 = log10(热度 + 1) + 首次发布时间（秒） / 45000
```

- 被引用比收藏的权重高：引用表示有人专门为它发了帖。
- `log10` 让刷量的收益递减：热度每涨 10 倍，相当于晚发布 12.5 小时。
- 榜单只保留前 1000 名。

## 收藏

只能收藏已发布的图纸，包括自己的。图纸被撤回、删除后收藏记录保留，用户仍可以取消收藏。

### PUT /patterns/{id}/favorite

收藏，没有请求体。**幂等**。

```json
{ "favorited": true, "favorites": 13 }
```

- 看不到的图纸：404 `PATTERN_NOT_FOUND`。
- 自己未发布的图纸：409 `PATTERN_STATUS_INVALID`。

### DELETE /patterns/{id}/favorite

取消收藏，没有请求体。**幂等**，不看图纸当前的状态。

```json
{ "favorited": false, "favorites": 12 }
```

没收藏过、而且看不到这张图纸时返回 404。

### GET /patterns/favorites

我的收藏，按收藏时间倒序，页码分页。已删除的图纸不出现；被撤回或下架的图纸只返回 `id`、`state` 和收藏时间，前端显示「图纸暂不可见」。

```json
{
  "items": [
    {
      "id": 12,
      "state": "VISIBLE",
      "title": "小爱心",
      "width": 3,
      "height": 2,
      "beadCount": 5,
      "colorCount": 2,
      "favorites": 13,
      "refCount": 2,
      "thumbnailUrl": "",
      "author": { "id": 1, "nickName": "拼豆小白", "icon": "" },
      "favoriteTime": "2026-12-02T08:30:00Z"
    },
    { "id": 15, "state": "HIDDEN", "favoriteTime": "2026-12-01T10:00:00Z" }
  ],
  "total": 2
}
```

## 计划中

### GET /patterns/{id}/thumbnail 📋

把 grid 画成小 PNG 返回，列表的 `thumbnailUrl` 指向它，地址带 `?v={version}`，内容一改地址就变，可以让浏览器长期缓存。

## 错误码

| code | 状态码 | 场景 |
| --- | --- | --- |
| `PATTERN_NOT_FOUND` | 404 | 不存在、已删除，或看不到（别人的草稿、平台下架） |
| `PATTERN_FORBIDDEN` | 403 | 保存、发布、撤回、删除别人已发布的图纸 |
| `PATTERN_VERSION_CONFLICT` | 409 | 保存时版本号不一致 |
| `PATTERN_STATUS_INVALID` | 409 | 发布或撤回平台下架的图纸；收藏自己未发布的图纸 |
| `PATTERN_EMPTY` | 409 | 发布空图纸，或把已发布的图纸保存成空图纸 |
| `PATTERN_GRID_INVALID` | 400 | grid 长度不对，或有值超出 palette |
| `PATTERN_PALETTE_INVALID` | 400 | palette 为空、超过 255 色、有重复、色号不存在或品牌不一致 |
