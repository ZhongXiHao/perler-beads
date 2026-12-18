# 接口文档

拼豆社区后端的 HTTP 接口，按模块分成四份：

| 文档 | 内容 |
| --- | --- |
| [用户与关注](users.md) | 登录、用户主页、关注、粉丝、共同关注、关注 Feed |
| [图纸](patterns.md) | 色卡、图纸增删改查、发布与撤回、用色统计、收藏、热门图纸榜 |
| [帖子](posts.md) | 图片上传、帖子、点赞、评论、热门帖子榜 |
| [店铺与优惠券](shops.md) | 店铺详情、附近的店、商家管理、发券、秒杀下单、普通券购买 |

## 通用约定

### 地址

所有路径都在 context-path `/api` 下。本地开发时后端是 `http://localhost:8080/api`；前端开发服务器把 `/api` 代理到 8080。下文的路径都省略 `/api`。

### 登录

1. `POST /user/code` 发送验证码。开发阶段不接短信服务，验证码打印在后端日志里（`[开发] 登录验证码`）。
2. `POST /user/login` 换取 token。手机号第一次登录时自动注册。
3. 之后的请求带上请求头 `Authorization: Bearer <token>`。登录态存在 Redis，30 分钟无操作过期，每次请求自动续期。

除非标为「公开」，接口都要登录，未登录返回 401。公开接口也会识别登录用户，例如返回「我是否已收藏」。

### 成功响应

不包一层 `{success, data}`，用 HTTP 状态码表示成败：

| 状态码 | 场景 |
| --- | --- |
| 200 | body 就是数据本身 |
| 201 | 创建成功，body 是新资源；能按 id 查询的资源还带 `Location` 头 |
| 204 | 没有 body，例如删除、退出登录 |

### 错误响应

失败时返回 [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) 的 Problem Details，`Content-Type: application/problem+json`，并多一个业务错误码 `code`：

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "图纸已被修改，请刷新后重试",
  "instance": "/api/patterns/12",
  "code": "PATTERN_VERSION_CONFLICT"
}
```

- `detail` 是给用户看的提示，前端可以直接显示。
- 同一个状态码可能对应多种业务错误（409 可能是版本冲突，也可能是秒杀已抢完），前端按 `code` 区分，不要解析 `detail` 的文字。
- 请求体校验失败时 `code` 是 `BAD_REQUEST`，并带 `errors` 列出每个字段：

  ```json
  {
    "status": 400,
    "detail": "请求参数错误",
    "code": "BAD_REQUEST",
    "errors": [ { "field": "title", "message": "不能为空" } ]
  }
  ```

- 框架层面的错误（参数类型不对、405、413 上传过大等）也是 Problem Details，但没有 `code`，按 `status` 处理。
- 服务器内部错误统一返回 500 和固定提示，不暴露堆栈。

| 状态码 | 含义 |
| --- | --- |
| 400 | 参数错误 |
| 401 | 未登录，或 token 过期 |
| 403 | 能看到资源，但没有权限操作 |
| 404 | 资源不存在。**看不到的资源（例如别人的草稿）也返回 404**，不暴露它的存在 |
| 409 | 状态冲突：版本号不一致、状态不允许、秒杀已抢完等 |

各模块的错误码列在对应文档末尾。

### 分页

**页码分页** `PageResult`，用于普通列表：

| 参数 | 说明 |
| --- | --- |
| `page` | 从 1 开始，默认 1；小于 1 按 1 处理 |
| `size` | 默认 20，最大 50；小于 1 按 20，超过 50 按 50 |

```json
{ "items": [], "total": 0 }
```

页码超出范围时返回 200 和空的 `items`。

**滚动分页** `ScrollResult`，用于不断有新数据插入的关注 Feed，见 [用户与关注](users.md#get-postsfeed)：

```json
{ "items": [], "minTime": 1765180800000, "offset": 1 }
```

### 数据格式

- **时间**：ISO 8601 的 UTC 时间，例如 `"2026-11-25T14:05:57Z"`，前端按本地时区显示。Feed 的 `minTime` 例外，是毫秒时间戳。
- **金额**：单位是分，整数。
- **枚举**：接口里用枚举名（如 `"PUBLISHED"`），传入不存在的值返回 400。
- **订单号**：返回字符串。它超过了 JavaScript 能精确表示的最大整数 2⁵³，按数字返回时最后几位会出错。
- **图片**：`images` 是 URL 数组，只接受本站上传接口返回的地址。

### 幂等

点赞、收藏、关注这类开关都拆成 `PUT`（打开）和 `DELETE`（关闭）两个接口，重复调用结果不变，不做「切换」接口：切换接口在双击或网络重试时会把状态改回去。

## 接口总表

状态：✅ 已实现；🚧 设计已定，正在开发；📋 计划中。

### 用户与关注

| 方法 | 路径 | 登录 | 说明 | 状态 |
| --- | --- | --- | --- | --- |
| POST | `/user/code` | 公开 | 发送验证码 | ✅ |
| POST | `/user/login` | 公开 | 验证码登录，首次登录自动注册 | ✅ |
| GET | `/user/me` | 是 | 当前登录用户 | ✅ |
| POST | `/user/logout` | 是 | 退出登录 | ✅ |
| GET | `/users/{id}` | 公开 | 用户主页信息 | ✅ |
| PUT | `/users/{id}/follow` | 是 | 关注 | ✅ |
| DELETE | `/users/{id}/follow` | 是 | 取关 | ✅ |
| GET | `/users/{id}/followees` | 公开 | 他关注的人 | ✅ |
| GET | `/users/{id}/fans` | 公开 | 他的粉丝 | ✅ |
| GET | `/users/{id}/common-follows` | 是 | 我和他的共同关注 | ✅ |
| GET | `/posts/feed` | 是 | 关注的人发的帖子，滚动分页 | ✅ |

### 图纸

| 方法 | 路径 | 登录 | 说明 | 状态 |
| --- | --- | --- | --- | --- |
| GET | `/bead-colors` | 公开 | 色卡 | ✅ |
| POST | `/patterns` | 是 | 新建图纸（草稿） | ✅ |
| GET | `/patterns/{id}` | 公开 | 图纸详情，含 palette 和 grid | ✅ |
| PUT | `/patterns/{id}` | 是 | 整张保存，乐观锁 | ✅ |
| POST | `/patterns/{id}/publish` | 是 | 发布 | ✅ |
| POST | `/patterns/{id}/unpublish` | 是 | 撤回成草稿 | ✅ |
| DELETE | `/patterns/{id}` | 是 | 删除 | ✅ |
| GET | `/patterns/{id}/colors` | 公开 | 用色统计和采购清单 | ✅ |
| GET | `/patterns/mine` | 是 | 我的图纸 | ✅ |
| GET | `/patterns` | 公开 | 已发布图纸 | ✅ |
| GET | `/patterns/hot` | 公开 | 热门图纸榜 | ✅ |
| PUT | `/patterns/{id}/favorite` | 是 | 收藏 | ✅ |
| DELETE | `/patterns/{id}/favorite` | 是 | 取消收藏 | ✅ |
| GET | `/patterns/favorites` | 是 | 我的收藏 | ✅ |
| GET | `/patterns/{id}/thumbnail` | 公开 | 缩略图 PNG | 📋 |

### 帖子

| 方法 | 路径 | 登录 | 说明 | 状态 |
| --- | --- | --- | --- | --- |
| POST | `/uploads/images` | 是 | 上传图片 | ✅ |
| POST | `/posts` | 是 | 发帖 | ✅ |
| GET | `/posts/{id}` | 公开 | 帖子详情 | ✅ |
| DELETE | `/posts/{id}` | 是 | 删除帖子 | ✅ |
| GET | `/posts` | 公开 | 最新帖子，可按类型、作者筛选 | ✅ |
| GET | `/posts/hot` | 公开 | 热门帖子榜 | ✅ |
| PUT | `/posts/{id}/like` | 是 | 点赞 | ✅ |
| DELETE | `/posts/{id}/like` | 是 | 取消点赞 | ✅ |
| GET | `/posts/{id}/likes` | 公开 | 最早点赞的 5 个人 | ✅ |
| POST | `/posts/{id}/comments` | 是 | 发表评论 | ✅ |
| GET | `/posts/{id}/comments` | 公开 | 评论列表 | ✅ |
| DELETE | `/comments/{id}` | 是 | 删除评论 | ✅ |

### 店铺与优惠券

| 方法 | 路径 | 登录 | 说明 | 状态 |
| --- | --- | --- | --- | --- |
| GET | `/shops/{id}` | 公开 | 店铺详情 | ✅ |
| GET | `/shops/nearby` | 公开 | 附近的店，按距离排序 | ✅ |
| GET | `/shops/mine` | 是 | 我管理的店 | ✅ |
| PUT | `/shops/{id}` | 店主 | 修改店铺资料 | ✅ |
| GET | `/shops/{id}/vouchers` | 公开 | 店铺在售的券 | ✅ |
| POST | `/shops/{id}/vouchers` | 店主 | 发券 | ✅ |
| POST | `/vouchers/{id}/seckill-orders` | 是 | 秒杀下单 | 🚧 |
| POST | `/vouchers/{id}/orders` | 是 | 购买普通券 | 🚧 |

### 之后的计划

下面的功能还没有设计接口，路径以实现时为准：

| 功能 | 说明 |
| --- | --- |
| 图纸编辑草稿 | 编辑中的格子存 Redis，按下标原地修改，定时落库 |
| 接口限流、防重复提交 | 验证码发送频率、秒杀限流、幂等键 |
| 秒杀异步下单 | 引入 RabbitMQ 后，秒杀下单返回 202，订单由消费者写库 |
| 我的订单、订单超时取消 | 和异步下单一起做 |
| 帖子浏览量 | HyperLogLog 统计 UV，详情和列表返回 `viewCount` |
| 每日签到 | BitMap |
