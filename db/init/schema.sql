-- =====================================================================
-- 拼豆社区 第一期建表脚本
--
-- 由 compose.yaml 挂载到 /docker-entrypoint-initdb.d，只在 MySQL 数据目录为空
-- （容器第一次创建）时执行，库名取自 MYSQL_DATABASE（perler_beads）。
-- 改了这个文件想重新建表：docker compose down -v 后再 up。
--
-- 约定：
--   1. 时间：所有 DATETIME 存 UTC。MySQL 以 --default-time-zone=+00:00 启动，
--      JDBC 连接带 connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true，
--      时区转换只在接口层做。
--   2. 不建物理外键，只建索引，关联关系在业务层维护。
--   3. 枚举字段用 TINYINT，不用 MySQL ENUM；取值写在列注释里，Java 侧用枚举 + TypeHandler。
--   4. 每张表带 create_time、update_time；内容表（post、comment、pattern）用 deleted 软删除。
--   5. 金额统一用 BIGINT 存「分」。
--   6. 点赞、签到、UV、排行、Feed 收件箱只放 Redis，不建表。
--   7. MQ 阶段的 local_message、convert_task 到时另建脚本追加。
-- =====================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------
-- 用户
-- ---------------------------------------------------------------------

CREATE TABLE `user` (
    `id`          BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT COMMENT '主键',
    `phone`       VARCHAR(11)      NOT NULL COMMENT '手机号',
    `nick_name`   VARCHAR(32)      NOT NULL DEFAULT '' COMMENT '昵称',
    `icon`        VARCHAR(255)     NOT NULL DEFAULT '' COMMENT '头像 URL',
    `role`        TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '角色：0 普通用户，1 商家',
    `create_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_phone` (`phone`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户';

CREATE TABLE `user_info` (
    `user_id`     BIGINT UNSIGNED NOT NULL COMMENT '用户 id，与 user.id 一对一',
    `introduce`   VARCHAR(128)    NOT NULL DEFAULT '' COMMENT '个人介绍',
    `fans`        INT UNSIGNED    NOT NULL DEFAULT 0 COMMENT '粉丝数（冗余计数）',
    `followee`    INT UNSIGNED    NOT NULL DEFAULT 0 COMMENT '关注数（冗余计数）',
    `create_time` DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户详情';

CREATE TABLE `follow` (
    `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`        BIGINT UNSIGNED NOT NULL COMMENT '关注者',
    `follow_user_id` BIGINT UNSIGNED NOT NULL COMMENT '被关注者',
    `create_time`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_follow` (`user_id`, `follow_user_id`),
    KEY `idx_follow_user` (`follow_user_id`) COMMENT '查粉丝列表'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '关注关系';

-- ---------------------------------------------------------------------
-- 帖子
-- ---------------------------------------------------------------------

CREATE TABLE `post` (
    `id`          BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`     BIGINT UNSIGNED  NOT NULL COMMENT '作者',
    `type`        TINYINT UNSIGNED NOT NULL COMMENT '类型：1 发布图纸，2 晒成品，3 探店打卡',
    `pattern_id`  BIGINT UNSIGNED  NULL     DEFAULT NULL COMMENT '关联图纸，可空',
    `shop_id`     BIGINT UNSIGNED  NULL     DEFAULT NULL COMMENT '关联店铺，可空',
    `title`       VARCHAR(64)      NOT NULL DEFAULT '' COMMENT '标题',
    `images`      VARCHAR(2048)    NOT NULL DEFAULT '' COMMENT '图片 URL，逗号分隔，最多 9 张',
    `content`     VARCHAR(2048)    NOT NULL DEFAULT '' COMMENT '正文',
    `liked`       INT UNSIGNED     NOT NULL DEFAULT 0 COMMENT '点赞数（冗余计数，明细在 Redis）',
    `comments`    INT UNSIGNED     NOT NULL DEFAULT 0 COMMENT '评论数（冗余计数）',
    `deleted`     TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '软删除：0 正常，1 已删除',
    `create_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_time` (`user_id`, `create_time`) COMMENT '个人主页帖子列表',
    KEY `idx_pattern` (`pattern_id`),
    KEY `idx_shop` (`shop_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '帖子';

CREATE TABLE `comment` (
    `id`          BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT COMMENT '主键',
    `post_id`     BIGINT UNSIGNED  NOT NULL COMMENT '所属帖子',
    `user_id`     BIGINT UNSIGNED  NOT NULL COMMENT '评论者',
    `parent_id`   BIGINT UNSIGNED  NOT NULL DEFAULT 0 COMMENT '父评论 id，0 表示一级评论（第一期只做一级）',
    `content`     VARCHAR(512)     NOT NULL COMMENT '内容',
    `deleted`     TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '软删除：0 正常，1 已删除',
    `create_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_post_parent_time` (`post_id`, `parent_id`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '评论';

-- ---------------------------------------------------------------------
-- 图纸
-- ---------------------------------------------------------------------

CREATE TABLE `bead_color` (
    `id`          INT UNSIGNED     NOT NULL AUTO_INCREMENT COMMENT '主键',
    `brand`       VARCHAR(32)      NOT NULL COMMENT '品牌',
    `code`        VARCHAR(16)      NOT NULL COMMENT '色号',
    `name`        VARCHAR(32)      NOT NULL DEFAULT '' COMMENT '颜色名',
    `hex`         CHAR(7)          NOT NULL COMMENT '颜色值，如 #FF0000',
    `is_dark`     TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '是否深色（渲染时决定格内文字用浅色）：0 否，1 是',
    `create_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_brand_code` (`brand`, `code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '全局色卡';

CREATE TABLE `pattern` (
    `id`            BIGINT UNSIGNED   NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`       BIGINT UNSIGNED   NOT NULL COMMENT '作者',
    `title`         VARCHAR(64)       NOT NULL DEFAULT '' COMMENT '标题',
    `width`         SMALLINT UNSIGNED NOT NULL COMMENT '宽（格）',
    `height`        SMALLINT UNSIGNED NOT NULL COMMENT '高（格）',
    `bead_size`     TINYINT UNSIGNED  NOT NULL DEFAULT 2 COMMENT '豆子规格：1 迷你 2.6mm，2 标准 5mm',
    `brand`         VARCHAR(32)       NOT NULL DEFAULT '' COMMENT '色卡品牌，对应 bead_color.brand',
    `style`         TINYINT UNSIGNED  NOT NULL DEFAULT 0 COMMENT '风格：0 未分类，其余取值见 Java 枚举',
    `bead_count`    INT UNSIGNED      NOT NULL DEFAULT 0 COMMENT '总豆数（非空格子数），保存时统计',
    `color_count`   SMALLINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '用色数，保存时统计',
    `favorites`     INT UNSIGNED      NOT NULL DEFAULT 0 COMMENT '收藏数（冗余计数）',
    `ref_count`     INT UNSIGNED      NOT NULL DEFAULT 0 COMMENT '被帖子引用数（冗余计数）',
    `status`        TINYINT UNSIGNED  NOT NULL DEFAULT 0 COMMENT '状态：0 草稿，1 已发布，2 已下架',
    `version`       INT UNSIGNED      NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    `thumbnail_url` VARCHAR(255)      NOT NULL DEFAULT '' COMMENT '缩略图 URL',
    `deleted`       TINYINT UNSIGNED  NOT NULL DEFAULT 0 COMMENT '软删除：0 正常，1 已删除',
    `create_time`   DATETIME          NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME          NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_time` (`user_id`, `create_time`) COMMENT '我的图纸',
    KEY `idx_status_time` (`status`, `create_time`) COMMENT '已发布图纸列表'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '图纸元数据（列表页只查这张表）';

CREATE TABLE `pattern_data` (
    `pattern_id`  BIGINT UNSIGNED  NOT NULL COMMENT '与 pattern.id 共用主键',
    `palette`     JSON             NOT NULL COMMENT '本图调色板：bead_color.id 数组，grid 里的值是它的下标',
    `grid`        MEDIUMBLOB       NOT NULL COMMENT '行优先展开的格子，index = y * width + x',
    `grid_format` TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '编码格式：1 每格 1 字节调色板下标（预留 RLE、2 字节编码）',
    `create_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`pattern_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '图纸网格（详情和编辑时才查）';

CREATE TABLE `pattern_color` (
    `pattern_id`  BIGINT UNSIGNED NOT NULL COMMENT '图纸',
    `color_id`    INT UNSIGNED    NOT NULL COMMENT 'bead_color.id',
    `cnt`         INT UNSIGNED    NOT NULL COMMENT '用量（颗），不含 5% 余量',
    `create_time` DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`pattern_id`, `color_id`),
    KEY `idx_color` (`color_id`) COMMENT '按颜色反查图纸'
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '图纸颜色用量';

CREATE TABLE `favorite` (
    `user_id`     BIGINT UNSIGNED NOT NULL COMMENT '用户',
    `pattern_id`  BIGINT UNSIGNED NOT NULL COMMENT '图纸',
    `create_time` DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '收藏时间',
    `update_time` DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`user_id`, `pattern_id`) COMMENT '联合主键防重复收藏',
    KEY `idx_pattern` (`pattern_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '图纸收藏';

-- ---------------------------------------------------------------------
-- 商户
-- ---------------------------------------------------------------------

CREATE TABLE `shop_type` (
    `id`          INT UNSIGNED     NOT NULL AUTO_INCREMENT COMMENT '主键',
    `name`        VARCHAR(32)      NOT NULL COMMENT '类型名',
    `icon`        VARCHAR(255)     NOT NULL DEFAULT '' COMMENT '图标 URL',
    `sort`        TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '排序，越小越靠前',
    `create_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '商户类型';

CREATE TABLE `shop` (
    `id`          BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT COMMENT '主键',
    `type_id`     INT UNSIGNED     NOT NULL COMMENT '商户类型',
    `owner_id`    BIGINT UNSIGNED  NULL     DEFAULT NULL COMMENT '店主（user.role = 1 的用户），可空表示未认领',
    `name`        VARCHAR(64)      NOT NULL COMMENT '店名',
    `images`      VARCHAR(2048)    NOT NULL DEFAULT '' COMMENT '图片 URL，逗号分隔',
    `area`        VARCHAR(64)      NOT NULL DEFAULT '' COMMENT '商圈',
    `address`     VARCHAR(255)     NOT NULL DEFAULT '' COMMENT '地址',
    `x`           DOUBLE           NOT NULL COMMENT '经度',
    `y`           DOUBLE           NOT NULL COMMENT '纬度',
    `avg_price`   BIGINT UNSIGNED  NOT NULL DEFAULT 0 COMMENT '人均价格（分）',
    `score`       TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '评分 ×10，如 45 表示 4.5',
    `open_hours`  VARCHAR(32)      NOT NULL DEFAULT '' COMMENT '营业时间，如 10:00-22:00',
    `create_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_type` (`type_id`),
    KEY `idx_owner` (`owner_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '实体拼豆店';

-- ---------------------------------------------------------------------
-- 优惠券
-- ---------------------------------------------------------------------

CREATE TABLE `voucher` (
    `id`           BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT COMMENT '主键',
    `shop_id`      BIGINT UNSIGNED  NOT NULL COMMENT '所属店铺',
    `title`        VARCHAR(64)      NOT NULL COMMENT '标题',
    `sub_title`    VARCHAR(255)     NOT NULL DEFAULT '' COMMENT '副标题',
    `rules`        VARCHAR(1024)    NOT NULL DEFAULT '' COMMENT '使用规则',
    `pay_value`    BIGINT UNSIGNED  NOT NULL COMMENT '支付金额（分）',
    `actual_value` BIGINT UNSIGNED  NOT NULL COMMENT '抵扣金额（分）',
    `type`         TINYINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '类型：0 普通券，1 秒杀券',
    `status`       TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '状态：1 上架，2 下架，3 过期',
    `create_time`  DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`  DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_shop` (`shop_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '优惠券';

CREATE TABLE `seckill_voucher` (
    `voucher_id`  BIGINT UNSIGNED NOT NULL COMMENT '与 voucher.id 共用主键',
    `stock`       INT UNSIGNED    NOT NULL COMMENT '库存',
    `begin_time`  DATETIME        NOT NULL COMMENT '开始时间（UTC）',
    `end_time`    DATETIME        NOT NULL COMMENT '结束时间（UTC）',
    `create_time` DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`voucher_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '秒杀券扩展';

CREATE TABLE `voucher_order` (
    `id`          BIGINT UNSIGNED  NOT NULL COMMENT '全局 ID（Redis icr 生成），非自增',
    `user_id`     BIGINT UNSIGNED  NOT NULL COMMENT '下单用户',
    `voucher_id`  BIGINT UNSIGNED  NOT NULL COMMENT '优惠券',
    `pay_type`    TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '支付方式：1 余额，2 支付宝，3 微信',
    `status`      TINYINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '状态：1 未支付，2 已支付，3 已核销，4 已取消，5 退款中，6 已退款',
    `pay_time`    DATETIME         NULL     DEFAULT NULL COMMENT '支付时间',
    `use_time`    DATETIME         NULL     DEFAULT NULL COMMENT '核销时间',
    `refund_time` DATETIME         NULL     DEFAULT NULL COMMENT '退款时间',
    `create_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
    `update_time` DATETIME         NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_voucher` (`user_id`, `voucher_id`) COMMENT '一人一单兜底校验、我的订单',
    KEY `idx_voucher` (`voucher_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '券订单';
