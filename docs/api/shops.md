# 店铺与优惠券

店铺详情、附近的店、商家管理自己的店、发券、秒杀下单和普通券购买。通用约定见 [接口文档](README.md)。

状态：店铺和发券已实现；秒杀下单、普通券购买 🚧 设计已定，正在开发，下面写的是确定的接口约定。

## 数据约定

### 店铺

```json
{
  "id": 1,
  "name": "豆趣拼豆体验馆（五角场店）",
  "images": [],
  "area": "五角场",
  "address": "杨浦区淞沪路 100 号",
  "x": 121.514,
  "y": 31.299,
  "avgPrice": 6800,
  "score": 47,
  "openHours": "10:00-22:00",
  "mine": false
}
```

| 字段 | 说明 |
| --- | --- |
| `x`、`y` | **经度**、纬度 |
| `avgPrice` | 人均价格，单位分 |
| `score` | 评分 × 10，47 表示 4.7 |
| `openHours` | `HH:mm-HH:mm`；结束早于开始表示营业到第二天，例如 `18:00-02:00`；可以为空字符串 |
| `mine` | 当前访问者是不是店主，前端用来显示「管理」按钮；未登录为 `false` |

### 券

```json
{
  "id": 2,
  "shopId": 1,
  "title": "100 元代金券",
  "subTitle": "限时秒杀，每人一张",
  "rules": "全场通用\n不可与其他优惠同享",
  "payValue": 3990,
  "actualValue": 10000,
  "type": "SECKILL",
  "seckill": {
    "stock": 100,
    "beginTime": "2026-11-24T13:54:33Z",
    "endTime": "2026-12-25T13:54:33Z"
  }
}
```

| 字段 | 说明 |
| --- | --- |
| `type` | `NORMAL` 普通券、`SECKILL` 秒杀券 |
| `payValue` | 售价，单位分 |
| `actualValue` | 抵扣金额，单位分 |
| `seckill` | 秒杀信息，普通券为 `null` |
| `seckill.stock` | 剩余库存，只用于展示，能不能抢到以下单结果为准 |
| `seckill.beginTime`、`endTime` | 秒杀时间，左闭右开，以服务器时间为准 |

### 商家权限

商家账号是 `role = 1` 的用户。改店铺资料、发券要同时满足：登录的是商家，而且是这家店的店主。

- 店铺不存在：404 `SHOP_NOT_FOUND`。
- 不是商家或不是店主：403 `SHOP_FORBIDDEN`。

商家能改自己店铺的资料、发普通券和秒杀券；不能新建店铺，不能修改或下架已经发出的券。

## 店铺

### GET /shops/{id}

公开。店铺不存在时 404 `SHOP_NOT_FOUND`。

### GET /shops/nearby

公开。附近的店，按距离从近到远，页码分页。

| 参数 | 说明 |
| --- | --- |
| `x`、`y` | 必填，经度、纬度。经度 -180~180，纬度 -85.05112878~85.05112878 |
| `radius` | 可选，搜索半径，单位米，默认 5000，范围 1~50000 |

响应 200，每一项是店铺的全部字段，再加上 `distance`（米，整数）：

```json
{
  "items": [
    { "id": 4, "name": "小像素手作室", "distance": 396, "...": "同店铺详情" },
    { "id": 3, "name": "方格子拼豆工坊", "distance": 2378, "...": "同店铺详情" }
  ],
  "total": 4
}
```

- 坐标超出范围：400 `SHOP_COORDINATE_INVALID`。经纬度传反时通常会落到这里。
- 半径超出范围：400 `SHOP_RADIUS_INVALID`。

### GET /shops/mine

要登录。我管理的店，返回店铺数组，不分页。普通用户返回空数组。

### PUT /shops/{id}

店主修改资料，**整体覆盖**，所有字段都要传。

```json
{
  "name": "豆趣拼豆体验馆（五角场店）",
  "images": [],
  "area": "五角场",
  "address": "杨浦区淞沪路 100 号",
  "x": 121.514,
  "y": 31.299,
  "avgPrice": 6800,
  "openHours": "10:00-22:00"
}
```

| 字段 | 规则 |
| --- | --- |
| `name` | 必填，1~64 字 |
| `images` | 最多 9 张，只能是本站上传的地址，不重复 |
| `area`、`address` | 最长 64、255 字，可以不传 |
| `x`、`y` | 必填，范围同附近的店 |
| `avgPrice` | 必填，≥ 0 |
| `openHours` | `HH:mm-HH:mm` 或不传；不接受 `24:00`，半夜打烊写 `00:00` |

响应 200，返回修改后的店铺。改了坐标后，附近的店立即按新位置计算。

## 券

### GET /shops/{id}/vouchers

公开。店铺在售的券，页码分页。

- 秒杀券排在前面。
- 已结束的秒杀券不显示；还没开始的会显示，前端按 `beginTime` 显示倒计时。
- 店铺不存在：404 `SHOP_NOT_FOUND`。

### POST /shops/{id}/vouchers

店主发券，用 `type` 区分普通券和秒杀券。

```json
{
  "type": "SECKILL",
  "title": "100 元代金券",
  "subTitle": "限时秒杀，每人一张",
  "rules": "全场通用",
  "payValue": 3990,
  "actualValue": 10000,
  "seckill": { "stock": 100, "beginTime": "2026-12-13T02:00:00Z", "endTime": "2026-12-20T02:00:00Z" }
}
```

| 字段 | 规则 |
| --- | --- |
| `type` | 必填 |
| `title` | 必填，最多 64 字 |
| `subTitle`、`rules` | 可选，最多 255、1024 字 |
| `payValue`、`actualValue` | 必填，1~1000000（1 万元），且售价低于抵扣金额 |
| `seckill` | 秒杀券必填，普通券不能传 |
| `seckill.stock` | 1~100000 |
| `seckill.beginTime`、`endTime` | 必填，开始早于结束，结束晚于现在；开始可以早于现在，表示立即开始。精确到秒 |

响应 201，返回券。

- 单个字段不合法：400 `BAD_REQUEST`，`errors` 列出字段。
- 字段之间的规则不满足（售价不低于抵扣金额、普通券带了 `seckill`、时间不对）：400 `VOUCHER_FIELDS_INVALID`，`detail` 是具体原因。

## 下单 🚧

### 订单号

两种券共用一个全局 ID 生成器，不用数据库自增：

```
订单号 = (当前秒 - 2026-01-01 的秒数) << 32 | 当天的序号
```

- 自增 id 是连续的，会暴露销量；异步下单时也需要在写库之前拿到订单号。
- 大致递增，写入 InnoDB 时页分裂少。
- **接口里返回字符串**：订单号超过 2⁵³，按数字返回时 JavaScript 会丢精度。

### POST /vouchers/{id}/seckill-orders

要登录，没有请求体。秒杀下单，**每人每张券只能抢一次**。

响应 201：

```json
{ "orderId": "128155811158425601" }
```

| 情况 | 返回 |
| --- | --- |
| 券不存在或已下架 | 404 `VOUCHER_NOT_FOUND` |
| 不是秒杀券 | 400 `VOUCHER_TYPE_MISMATCH` |
| 还没开始 / 已经结束 | 409 `SECKILL_NOT_STARTED` / `SECKILL_ENDED` |
| 已经抢过 | 409 `SECKILL_ALREADY_ORDERED` |
| 抢完了 | 409 `SECKILL_SOLD_OUT` |

- 第一次成功、但响应在网络上丢了时，重试会得到 `SECKILL_ALREADY_ORDERED`，不会多买，前端提示「已经抢到了」即可。
- 订单创建后是「未支付」状态。目前不做支付、取消和核销。
- 以后改成异步下单时，状态码改为 202，响应格式不变。

**怎么保证不超卖、不重复**：

1. Redis 里一段 Lua 脚本原子地完成「检查库存 → 检查是否抢过 → 扣库存、记下用户」，挡掉绝大多数请求，不用分布式锁。
2. 通过后在一个事务里写订单、扣 MySQL 库存。库里还有两道约束兜底：扣库存的 `UPDATE` 带 `stock > 0`，订单表有「用户 + 券」的唯一索引。
3. 写库失败时按原因补偿 Redis。即使补偿也失败，最坏是少卖，不会多卖。

### POST /vouchers/{id}/orders

要登录，没有请求体。买 1 张普通券。普通券没有库存，**不限购**，每次请求生成一张订单。

响应 201，格式同秒杀：

```json
{ "orderId": "128155811158425602" }
```

- 券不存在或已下架：404 `VOUCHER_NOT_FOUND`。
- 不是普通券：400 `VOUCHER_TYPE_MISMATCH`，不能借这个接口绕过秒杀的限制。
- 连点两次会生成两单，前端在请求期间禁用按钮；防重复提交计划之后用幂等键解决。

## 错误码

| code | 状态码 | 场景 |
| --- | --- | --- |
| `SHOP_NOT_FOUND` | 404 | 店铺不存在 |
| `SHOP_FORBIDDEN` | 403 | 不是商家，或不是这家店的店主 |
| `SHOP_IMAGES_INVALID` | 400 | 图片地址不合法或重复 |
| `SHOP_COORDINATE_INVALID` | 400 | 经纬度超出范围 |
| `SHOP_RADIUS_INVALID` | 400 | 搜索半径不在 1~50000 米之间 |
| `VOUCHER_NOT_FOUND` | 404 | 券不存在或已下架 |
| `VOUCHER_FIELDS_INVALID` | 400 | 发券时字段之间的规则不满足 |
| `VOUCHER_TYPE_MISMATCH` | 400 | 用秒杀接口买普通券，或反过来 |
| `SECKILL_NOT_STARTED` | 409 | 秒杀还没开始 |
| `SECKILL_ENDED` | 409 | 秒杀已结束 |
| `SECKILL_SOLD_OUT` | 409 | 已抢完 |
| `SECKILL_ALREADY_ORDERED` | 409 | 已经抢过 |
