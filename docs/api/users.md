# 用户与关注

登录、用户主页、关注关系和关注 Feed。通用约定见 [接口文档](README.md)。

## 登录

### POST /user/code

公开。发送登录验证码。

```json
{ "phone": "13800000001" }
```

响应 204。验证码 2 分钟内有效，登录成功后立即作废。开发阶段不发短信，验证码打印在后端日志里：`[开发] 登录验证码 phone=... code=...`。

### POST /user/login

公开。

```json
{ "phone": "13800000001", "code": "123456" }
```

响应 200：

```json
{ "token": "3f2a9c1e0b7d4e8a9c6b5d4e3f2a1b0c" }
```

- 手机号第一次登录时自动注册，昵称是 `豆友_手机尾号四位`。
- 之后的请求带 `Authorization: Bearer <token>`。登录态 30 分钟无操作过期，每次请求自动续期。

### GET /user/me

当前登录用户。

```json
{ "id": 1, "nickName": "拼豆小白", "icon": "", "role": 0 }
```

`role`：0 普通用户，1 商家。

### POST /user/logout

退出登录，token 立即失效。响应 204。

## 用户主页

### GET /users/{id}

公开。

```json
{
  "id": 2,
  "nickName": "像素画师",
  "icon": "",
  "introduce": "喜欢画像素风图纸",
  "fanCount": 1,
  "followeeCount": 2,
  "followed": false
}
```

- `followed`：当前访问者是否关注了他。未登录、看自己时为 `false`。
- 不返回手机号和角色。
- 他发的帖子用 `GET /posts?authorId={id}`。

## 关注

列表里的每个人用同一种格式：

```json
{ "id": 2, "nickName": "像素画师", "icon": "", "followed": true }
```

`followed` 永远表示「**当前访问者**是否关注了这个人」，用来显示「关注 / 已关注」按钮，不是「他是否关注了我」。未登录为 `false`；列表里出现访问者自己时也是 `false`，前端按 `id` 隐藏按钮。

### PUT /users/{id}/follow

关注，没有请求体。**幂等**：已经关注过再调用也返回 200，计数不变。

响应 200：

```json
{ "followed": true, "fanCount": 2 }
```

`fanCount` 是对方最新的粉丝数，前端可以直接更新主页上的数字。

- 关注自己：400 `USER_FOLLOW_SELF`。
- 用户不存在：404 `USER_NOT_FOUND`。

### DELETE /users/{id}/follow

取关，没有请求体。**幂等**：没关注过也返回 200。错误同关注。

```json
{ "followed": false, "fanCount": 1 }
```

### GET /users/{id}/followees

公开。他关注的人，最近关注的在前，页码分页。用户不存在时 404 `USER_NOT_FOUND`。

```json
{
  "items": [ { "id": 3, "nickName": "豆豆收藏家", "icon": "", "followed": false } ],
  "total": 2
}
```

### GET /users/{id}/fans

公开。他的粉丝，最近关注他的在前，格式同上。

### GET /users/{id}/common-follows

要登录。我和他都关注了的人，按用户 id 升序，最多 100 个，不分页。

```json
[ { "id": 3, "nickName": "豆豆收藏家", "icon": "", "followed": true } ]
```

- `id` 是自己时返回空数组。
- 用户不存在：404 `USER_NOT_FOUND`。

## 关注 Feed

### GET /posts/feed

要登录。我关注的人发的帖子，最新的在前，滚动分页。

| 参数 | 说明 |
| --- | --- |
| `max` | 上一页返回的 `minTime`；第一页不传 |
| `offset` | 上一页返回的 `offset`；第一页不传，默认 0，不能为负数 |
| `size` | 默认 20，最大 50 |

响应 200，每一项和 [帖子详情](posts.md#get-postsid) 相同：

```json
{
  "items": [ { "id": 5, "type": "SHOWCASE", "...": "同帖子详情" } ],
  "minTime": 1765180800000,
  "offset": 1
}
```

**翻页**：下一页把 `minTime` 作为 `max`、`offset` 原样带上。

**结束条件**：只有 `minTime` 为 0 才表示没有更多了。**不能用 `items` 为空来判断**：已删除的帖子、已取关的人的帖子在读取时被过滤掉，一页可能全被过滤，但后面还有。

**规则**：

- 发帖后推送到每个粉丝的收件箱（Redis ZSET），每人只保留最新的 1000 条。
- 只能看到关注之后对方发的帖子，关注时不补推以前的。
- 取关后看不到他的帖子；重新关注后，取关之前推送的又能看到，取关期间他发的不会补上。
- 自己发的帖子不在自己的 Feed 里。

为什么用 `max` + `offset` 而不是页码：Feed 一直有新帖子插到最前面，按页码翻会重复。`offset` 用来跳过和 `minTime` 同一毫秒、上一页已经返回过的帖子。

## 错误码

| code | 状态码 | 场景 |
| --- | --- | --- |
| `USER_CODE_INVALID` | 400 | 验证码错误、过期或已用过 |
| `USER_NOT_FOUND` | 404 | 用户不存在 |
| `USER_FOLLOW_SELF` | 400 | 关注或取关自己 |
