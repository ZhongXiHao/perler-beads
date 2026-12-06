package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.cache.CacheClient;
import com.cshlands.perler_beads.api.common.cache.CacheCodec;
import com.cshlands.perler_beads.api.common.exception.BizException;
import com.cshlands.perler_beads.api.common.page.PageQuery;
import com.cshlands.perler_beads.api.common.page.PageResult;
import com.cshlands.perler_beads.api.common.transaction.AfterCommit;
import com.cshlands.perler_beads.api.user.UserService;
import com.cshlands.perler_beads.api.user.UserVO;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
class PatternService {
    private static final Logger log = LoggerFactory.getLogger(PatternService.class);

    private final ColorService colorService;
    private final PatternMapper patternMapper;
    private final UserService userService;
    private final JsonMapper jsonMapper;
    private final FavoriteMapper favoriteMapper;
    private final PatternHotRank patternHotRank;
    private final CacheClient cacheClient;
    private final StringRedisTemplate redis;

    private static final TypeReference<List<Integer>> PALETTE_TYPE = new TypeReference<>() {
    };

    /** 元数据缓存（不含计数），约定见 docs/overview/后端规范/缓存.md。 */
    private static final String PATTERN_META_KEY_PREFIX = "cache:pattern:";   // + patternId
    private static final Duration PATTERN_META_TTL = Duration.ofMinutes(30);
    private static final Duration PATTERN_META_TTL_JITTER = Duration.ofMinutes(5);

    /** 内容缓存（palette + grid，二进制，格式见 PatternDataCodec）。和元数据一起删除。 */
    private static final String PATTERN_DATA_KEY_PREFIX = "cache:pattern:data:";   // + patternId
    private static final Duration PATTERN_DATA_TTL = Duration.ofMinutes(30);
    private static final Duration PATTERN_DATA_TTL_JITTER = Duration.ofMinutes(5);

    /** 计数缓存（收藏数、引用数），约定见 docs/overview/后端规范/缓存.md。 */
    private static final String PATTERN_STAT_KEY_PREFIX = "cache:pattern:stat:";   // + patternId
    private static final Duration PATTERN_STAT_TTL = Duration.ofSeconds(30);
    private static final Duration PATTERN_STAT_TTL_JITTER = Duration.ofSeconds(30);
    private static final String STAT_FAVORITES = "favorites";
    private static final String STAT_REF_COUNT = "refCount";

    /**
     * 用单独的 JsonMapper，不用注入的那个：缓存格式不该跟着接口的 JSON 配置（命名策略、日期格式）变，
     * 否则改一次接口配置，已有的缓存全部解码失败。
     */
    private static final CacheCodec<PatternMetaRow> PATTERN_META_CODEC = CacheCodec.json(new JsonMapper(), PatternMetaRow.class);

    /**
     * 图纸详情（GET /patterns/{id}）：看不到的图纸 404。
     * <p>
     * 只查一次 pattern 行，可见性判断和组装用同一份数据。分开查两次的话，两次之间图纸被撤回，
     * 判断时还是已发布、返回的却是草稿内容（复现过）；也多一次查询。
     * <p>
     * 元数据、内容、计数都先读缓存。内容和计数在可见性判断之后才读：不存在的 id 被元数据的空值标记挡住，
     * 看不到的图纸也不碰 BLOB 和计数（否则随机 id 能绕过空值缓存直接查库）。
     */
    PatternVO getDetail(Long patternId) {
        PatternMetaRow meta = requireVisible(readMetaCache(patternId));
        return assembleDetail(meta, readDataCache(meta.id()), requireStat(readStatCache(meta.id())));
    }

    /**
     * 计数查不到说明图纸已经被删除：读接口里元数据来自缓存（删除后缓存还没删，或读缓存之后才删）；
     * 发布、撤回没有事务，查元数据和查计数之间也可能被删。按 404 处理，不能把 null 交给 assembleDetail。
     */
    private static PatternStatRow requireStat(PatternStatRow stat) {
        if (stat == null) {
            throw new BizException(PatternErrorCode.PATTERN_NOT_FOUND);
        }
        return stat;
    }

    /**
     * 读元数据缓存，没命中查库并写回。不存在和已删除都返回 null（缓存为空值标记）；不判断可见性。
     * <p>
     * id ≤ 0 不可能存在，直接返回 null，不查缓存也不写空值标记。
     * 只给读接口用：写操作要读库里的最新数据（{@link #loadDetail}、{@link #loadForWrite}）。
     */
    private PatternMetaRow readMetaCache(Long patternId) {
        if (patternId == null || patternId <= 0) {
            return null;
        }
        return cacheClient.get(
                PATTERN_META_KEY_PREFIX + patternId,
                PATTERN_META_TTL, PATTERN_META_TTL_JITTER,
                PATTERN_META_CODEC,
                () -> patternMapper.selectPatternMetaById(patternId)
        );
    }

    /**
     * 读内容缓存（palette + grid），没命中查库并写回。调用方已经确认图纸存在、可见，所以没有空值：
     * 查不到 pattern_data 时 loader 抛异常（不缓存），不返回 null。只给读接口用，写操作用 {@link #loadPatternData}。
     */
    private PatternData readDataCache(long patternId) {
        return cacheClient.get(
                PATTERN_DATA_KEY_PREFIX + patternId,
                PATTERN_DATA_TTL, PATTERN_DATA_TTL_JITTER,
                PatternDataCodec.INSTANCE,
                () -> loadPatternData(patternId)
        );
    }

    /**
     * 查 pattern_data 并解析 palette 的 JSON。缓存的 loader 和写操作的响应共用：palette 只在查库时解析一次，
     * 缓存里存的是解析好的色号 id。
     * <p>
     * pattern 和 pattern_data 在同一个事务里写入，查不到说明数据本身坏了（不是客户端的错），抛 IllegalStateException；
     * 不能返回 null，否则缓存会把它当成「不存在」写进空值标记。
     */
    private PatternData loadPatternData(long patternId) {
        PatternDataRow row = patternMapper.selectPatternDataById(patternId);
        if (row == null) {
            throw new IllegalStateException("图纸 " + patternId + " 缺少 pattern_data");
        }
        List<Integer> palette;
        try {
            // "[142, 190]" -> [142, 190]，按 JSON 里的顺序
            palette = jsonMapper.readValue(row.palette(), PALETTE_TYPE);
        } catch (JacksonException e) {
            throw new IllegalStateException("图纸 " + patternId + " 的调色板 JSON 解析失败，palette=" + row.palette(), e);
        }
        return new PatternData(row.gridFormat(), palette, row.grid());
    }

    /**
     * 写操作（新建、保存、发布、撤回）返回的详情：直接查库，不判断可见性。
     * <p>
     * 调用方已经确认当前用户是作者、数据已经写好；新建和保存在事务里调用，读到的是本事务刚写入的数据。
     * 不读缓存：事务里的数据还没提交，缓存里的又可能是写之前的旧值（删除缓存失败时）。
     */
    private PatternVO loadDetail(long patternId) {
        PatternMetaRow meta = patternMapper.selectPatternMetaById(patternId);
        if (meta == null) {
            // 图纸只做软删除，写操作刚确认过它存在
            throw new IllegalStateException("图纸 " + patternId + " 不存在");
        }
        return assembleDetail(meta, loadPatternData(patternId), requireStat(patternMapper.selectPatternStatById(patternId)));
    }

    /**
     * getDetail 和 loadDetail 共用：展开色卡、补作者和 favorited，组装成 VO。不判断可见性。
     * 元数据、内容、计数由调用方传入：读接口来自缓存，写操作来自数据库（响应里的计数是实时的）。
     */
    private PatternVO assembleDetail(PatternMetaRow meta, PatternData data, PatternStatRow stat) {
        Long id = meta.id();
        List<ColorVO> colors = getColors(data.palette(), id);
        UserVO author = requireAuthors(List.of(meta.userId())).get(meta.userId());
        return PatternVO.fromPattern(meta, data, colors, author, stat.favorites(), stat.refCount(), isFavorited(currentUserId(), id));
    }

    /**
     * 读计数缓存（Hash，字段 favorites、refCount），没命中查库并写回。只给 getDetail 用，写操作的响应直接查库。
     * <p>
     * 和元数据、内容不同：不加锁（重建只是按主键查两列，并发多查几次也便宜）；写操作、收藏、引用都不删它，
     * 靠 30 秒 + 0~30 秒的 TTL 刷新，所以详情里的计数最多晚 1 分钟。不走 CacheClient（它存字节串，没有 Hash），
     * 但开关和出错降级照它的规则：开关关闭时直接查库；Redis 出错时查库、记 warn，不让接口 500。
     *
     * @return 图纸已删除（查不到计数）时为 null，不缓存
     */
    private PatternStatRow readStatCache(long patternId) {
        if (!cacheClient.isEnabled()) {
            return patternMapper.selectPatternStatById(patternId);
        }
        String key = PATTERN_STAT_KEY_PREFIX + patternId;
        Map<Object, Object> hash;
        try {
            hash = redis.opsForHash().entries(key);
        } catch (RuntimeException e) {
            // 读不了多半也写不了：直接查库，不再写回
            log.warn("读计数缓存失败，直接查库、不写缓存，key={}", key, e);
            return patternMapper.selectPatternStatById(patternId);
        }
        PatternStatRow cached = parseStat(key, hash);
        if (cached != null) {
            return cached;
        }
        PatternStatRow stat = patternMapper.selectPatternStatById(patternId);
        if (stat != null) {
            writeStatCache(key, stat);
        }
        return stat;
    }

    /** 命中时返回计数；没命中（key 不存在）或数据有误时返回 null，有误的会在写回时被 HSET 覆盖。 */
    private static PatternStatRow parseStat(String key, Map<Object, Object> hash) {
        if (hash.isEmpty()) {
            return null;   // key 不存在时 HGETALL 返回空（Redis 不保留空 Hash）：正常的没命中，不记日志
        }
        try {
            return new PatternStatRow(
                    Integer.parseInt((String) hash.get(STAT_FAVORITES)),
                    Integer.parseInt((String) hash.get(STAT_REF_COUNT)));
        } catch (NumberFormatException e) {
            // 缺字段（parseInt(null)）或不是数字
            log.warn("计数缓存数据有误，当作没命中，key={}，内容={}", key, hash);
            return null;
        }
    }

    /**
     * HSET 和 EXPIRE 放在一个 MULTI/EXEC 里：分两次的话，中间失败会留下一个永不过期、再也不会刷新的计数。
     * 包在 SessionCallback 里，几条命令才会用同一个连接（否则 MULTI、HSET、EXEC 可能落在不同连接上）。
     * 写入失败只记 warn。
     */
    private void writeStatCache(String key, PatternStatRow stat) {
        Map<String, String> fields = Map.of(
                STAT_FAVORITES, String.valueOf(stat.favorites()),
                STAT_REF_COUNT, String.valueOf(stat.refCount()));
        Duration ttl = PATTERN_STAT_TTL.plusMillis(ThreadLocalRandom.current().nextLong(PATTERN_STAT_TTL_JITTER.toMillis() + 1));
        try {
            redis.execute(new SessionCallback<List<Object>>() {
                @Override
                @SuppressWarnings({"unchecked", "rawtypes"})
                public List<Object> execute(RedisOperations ops) throws DataAccessException {
                    ops.multi();
                    ops.opsForHash().putAll(key, fields);
                    ops.expire(key, ttl);
                    return ops.exec();
                }
            });
        } catch (RuntimeException e) {
            log.warn("写计数缓存失败，key={}", key, e);
        }
    }

    private List<ColorVO> getColors(List<Integer> paletteList, Long id) {
        // getColorsByIds 按传入的顺序返回、跳过查不到的 id：数量和 palette 长度一致，才说明每个 id 都查到了
        List<ColorVO> colors = colorService.getColorsByIds(paletteList);
        if (colors.size() != paletteList.size()) {
            throw new IllegalStateException("图纸 " + id + " 的调色板中有不存在的色号，palette=" + paletteList
                    + "，查到的色号=" + colors.stream().map(ColorVO::id).toList());
        }
        // 已经是 palette 原顺序：前端用 palette[v - 1] 取格子颜色
        return colors;
    }

    private static PatternRow requireVisible(PatternRow row) {
        LoginUser viewer = UserHolder.get();   // 公开接口，可能为 null
        Long viewerId = viewer == null ? null : viewer.id();
        if (!PatternVisibility.canView(row, viewerId)) {
            throw new BizException(PatternErrorCode.PATTERN_NOT_FOUND);
        }
        return row;
    }

    private static PatternMetaRow requireVisible(PatternMetaRow row) {
        LoginUser viewer = UserHolder.get();   // 公开接口，可能为 null
        Long viewerId = viewer == null ? null : viewer.id();
        if (!PatternVisibility.canView(row, viewerId)) {
            throw new BizException(PatternErrorCode.PATTERN_NOT_FOUND);
        }
        return row;
    }

    @Transactional
    PatternVO create(NewPatternRequest request) {
        List<Integer> palette = request.palette();

        int[] counts = validateGrid(request);

        int beadCount = request.grid().length - counts[0]; // 非空格子数量
        List<PatternColor> usages = calculateUsage(counts, palette);
        int colorCount = usages.size();

        NewPattern pattern = NewPattern.fromRequest(request, UserHolder.require().id(), beadCount, colorCount);
        // List<Integer> 序列化不会失败；Jackson 3 的异常都是非受检的，不需要 try/catch
        String paletteJson = jsonMapper.writeValueAsString(palette);

        patternMapper.insert(pattern);
        patternMapper.insertData(pattern.getId(), paletteJson, request.grid());
        if (!usages.isEmpty()) {
            patternMapper.insertColors(pattern.getId(), usages);
        }
        // id 是自增的、可以猜到：提交前有人请求过这个 id 的话，缓存里是空值标记，不删的话新图纸 2 分钟内都是 404
        evictCacheAfterCommit(pattern.getId());
        return loadDetail(pattern.getId());
    }

    private static List<PatternColor> calculateUsage(int[] counts, List<Integer> palette) {
        List<PatternColor> usages = new ArrayList<>();
        for (int v = 1; v < counts.length; v++) {
            if (counts[v] > 0) {
                usages.add(new PatternColor(palette.get(v - 1), counts[v]));  // (colorId, cnt)
            }
        }
        return usages;
    }

    private int[] validateGrid(PatternRequest request) {
        List<Integer> palette = request.palette();
        // 解码 grid 数据，且解码后长度 = width × height，每个值 ≤ palette 长度
        byte[] grid = request.grid();
        if (grid.length != request.width() * request.height()) {
            throw new BizException(PatternErrorCode.PATTERN_GRID_INVALID, "grid 数据长度不正确");
        }

        int[] counts = new int[palette.size() + 1]; // 0~size
        for (byte b : grid) {
            int v = b & 0xFF; // 转成 0~255 的无符号值
            if (v > palette.size()) { // 0 是空格子，1..size 对应 palette[v - 1]
                throw new BizException(PatternErrorCode.PATTERN_GRID_INVALID, "grid 中有超出调色板的值 " + v + "，调色板只有 " + palette.size() + " 色");
            }
            counts[v]++;
        }

        String brand = request.brand();
        // 色卡在进程内存里（ColorService），不查库
        Set<Integer> colorSet = colorService.getColors(brand, null).stream().map(ColorVO::id).collect(Collectors.toSet());
        if (colorSet.isEmpty()) {
            throw new BizException(PatternErrorCode.PATTERN_PALETTE_INVALID, "品牌不存在或没有颜色");
        }

        // 1~255 个不重复的色号 id，都存在且属于 brand
        Set<Integer> seen = new HashSet<>(palette.size());
        for (Integer colorId : palette) {
            if (!colorSet.contains(colorId)) {
                throw new BizException(PatternErrorCode.PATTERN_PALETTE_INVALID, "调色板中包含不存在的色号 id " + colorId + "，或不属于品牌 " + brand);
            }
            if (!seen.add(colorId)) {
                throw new BizException(PatternErrorCode.PATTERN_PALETTE_INVALID, "调色板中包含重复的色号 id " + colorId);
            }
        }
        return counts;
    }

    /**
     * 整张保存图纸内容，不改状态。
     * <p>
     * 版本号不一致时直接返回 409，不重试：请求里的整张图纸是基于旧版本编辑的，重试提交的还是同一份旧内容，
     * 冲突不会自己消失，只能让用户刷新后决定。自动重试只适合「不依赖旧值」的操作，比如库存减 1。
     */
    @Transactional
    PatternVO update(long patternId, UpdatePatternRequest request) {
        PatternRow row = loadForWrite(patternId);
        // 快速失败：明显过期的请求不用再做后面的校验和查库
        if (!Objects.equals(row.version(), request.version())) {
            throw new BizException(PatternErrorCode.PATTERN_VERSION_CONFLICT);
        }

        int[] counts = validateGrid(request);
        int beadCount = request.grid().length - counts[0]; // 非空格子数量
        // 已发布的图纸不能是空图纸：想清空就先撤回成草稿
        if (beadCount == 0 && row.status() == PatternStatus.PUBLISHED) {
            throw new BizException(PatternErrorCode.PATTERN_EMPTY, "已发布的图纸不能保存为空图纸，请先撤回");
        }
        List<PatternColor> usages = calculateUsage(counts, request.palette());
        int colorCount = usages.size();

        UpdatePattern pattern = UpdatePattern.fromRequest(request, row.userId(), beadCount, colorCount);
        // 真正的并发保护在 UPDATE 的 WHERE 上。上面已确认图纸存在、是作者、版本一致，这里还影响 0 行，
        // 说明在检查和更新之间有别的请求抢先保存、删除或发布（且新内容为空）了这张图纸。
        // 不再细分原因：事务里重新查询读到的是快照，分不准；统一让用户刷新后重试，刷新后会看到准确的提示
        if (patternMapper.updatePattern(patternId, pattern, PatternStatus.PUBLISHED) == 0) {
            throw new BizException(PatternErrorCode.PATTERN_VERSION_CONFLICT);
        }

        String paletteJson = jsonMapper.writeValueAsString(request.palette());
        patternMapper.updatePatternData(patternId, paletteJson, request.grid());
        patternMapper.deletePatternColors(patternId);
        if (!usages.isEmpty()) {
            patternMapper.insertColors(patternId, usages);
        }
        // UPDATE 会清空 MyBatis 一级缓存，这里查到的是更新后的数据
        evictCacheAfterCommit(patternId);
        return loadDetail(patternId);
    }

    /**
     * 发布：DRAFT → PUBLISHED。已发布时幂等返回，平台下架时 409，空图纸 409 PATTERN_EMPTY。
     * 成功后加入热门榜（撤回再发布继承原来的热度）。
     */
    PatternVO publish(long patternId) {
        PatternVO detail = transition(patternId, PatternStatus.DRAFT, PatternStatus.PUBLISHED);
        syncHotRank(patternId);
        return detail;
    }

    /**
     * 作者撤回：PUBLISHED → DRAFT。已是草稿时幂等返回，平台下架时 409。成功后移出热门榜。
     */
    PatternVO unpublish(long patternId) {
        PatternVO detail = transition(patternId, PatternStatus.PUBLISHED, PatternStatus.DRAFT);
        syncHotRank(patternId);
        return detail;
    }

    /**
     * 热门图纸榜：ZREVRANGE 取一页 id → 一次 IN 查询（只要已发布、未删除）→ 按榜单顺序排好 → 补作者和 favorited。
     * <p>
     * 撤回、删除和重新算分并发时榜单里可能残留看不到的图纸，查询时过滤掉：这一页少一条，total（ZCARD）多 1，接受。
     * 榜单的重建在启动时做（{@link PatternHotRank#rebuildIfMissing}），这里只读。
     */
    PageResult<PatternListItemVO> getHotPatterns(PageQuery query) {
        List<Long> patternIds = patternHotRank.getHotPatternIds(query.offset(), query.size());
        long total = patternHotRank.getHotPatternCount();
        if (patternIds.isEmpty()) {
            return new PageResult<>(List.of(), total);
        }
        Map<Long, PatternSummaryRow> rows = patternMapper.selectPatternsByIds(patternIds, PatternStatus.PUBLISHED).stream()
                .collect(Collectors.toMap(PatternSummaryRow::id, row -> row));
        List<PatternSummaryRow> sorted = patternIds.stream().map(rows::get).filter(Objects::nonNull).toList();
        return new PageResult<>(toPatternListItemVOs(sorted, currentUserId()), total);
    }

    /** 公开列表和热门榜共用：转成 VO，批量补作者和 favorited。 */
    private List<PatternListItemVO> toPatternListItemVOs(List<PatternSummaryRow> rows, Long viewerId) {
        Map<Long, UserVO> authors = requireAuthors(rows.stream().map(PatternSummaryRow::userId).toList());
        Set<Long> favorited = favoritedAmong(viewerId, rows.stream().map(PatternSummaryRow::id).toList());
        return rows.stream()
                .map(row -> PatternListItemVO.from(row, authors.get(row.userId()), favorited.contains(row.id())))
                .toList();
    }

    /**
     * 发布、撤回之后按图纸当前的状态同步榜单：已发布就算分写入，否则移除（{@link PatternHotRank#addOrUpdatePatternScore}
     * 会重新读一次图纸）。
     * <p>
     * 撤回不能直接 ZREM：transition 没有事务，撤回的 UPDATE 和 ZREM 之间如果有一次发布完成了（UPDATE 加 ZADD），
     * 后到的 ZREM 会把已发布的图纸移出榜单。按当前状态算，谁后执行都以库里的状态为准。
     * 幂等分支也同步一次：结果不变，还能顺手修正之前不一致的数据。只有 transition 抛异常（404、409）时不动榜单。
     */
    private void syncHotRank(long patternId) {
        patternHotRank.addOrUpdatePatternScore(patternId);
    }

    /**
     * 作者可做的状态流转（from → to），发布和撤回共用。
     * <p>
     * 不需要 @Transactional：只有一条 UPDATE，本身是原子的；不在事务里时每次 Mapper 调用都是新的 SqlSession，
     * 影响 0 行后重新加载一定能读到最新状态。
     */
    private PatternVO transition(long patternId, PatternStatus from, PatternStatus to) {
        // 幂等直接 return，失败抛 404/409/400
        applyTransition(patternId, from, to);
        // 改完状态再删缓存（先删的话，删除和 UPDATE 之间的读请求会把旧状态写回去）。没有事务，不能用 AfterCommit。
        // 幂等分支也删：状态可能是别的请求刚改的，它的删除如果失败了，缓存里还是旧状态，这里顺手修正
        evictCache(patternId);
        return loadDetail(patternId);
    }

    private void applyTransition(long patternId, PatternStatus from, PatternStatus to) {
        PatternRow row = loadForWrite(patternId);
        if (row.status() == to) {
            return;
        }
        if (row.status() != from) {
            // 第一期只剩 OFF_SHELF 会走到这里：平台下架只能由平台恢复
            throw new BizException(PatternErrorCode.PATTERN_STATUS_INVALID);
        }
        // 已发布的图纸不能是空图纸
        boolean requireNonEmpty = to == PatternStatus.PUBLISHED;
        if (requireNonEmpty && row.beadCount() == 0) {
            throw new BizException(PatternErrorCode.PATTERN_EMPTY);
        }
        if (patternMapper.updateStatus(patternId, row.userId(), from, to, requireNonEmpty) == 0) {
            // 检查之后、更新之前，状态被别的请求改了、图纸被删了或被保存成了空图纸：重新判断一次
            PatternRow now = loadForWrite(patternId);   // 被删了在这里抛 404
            if (now.status() == to) {
                return;
            }
            if (requireNonEmpty && now.status() == from && now.beadCount() == 0) {
                throw new BizException(PatternErrorCode.PATTERN_EMPTY);
            }
            throw new BizException(PatternErrorCode.PATTERN_STATUS_INVALID);
        }
    }

    /**
     * 软删除，任何状态都能删。
     * <p>
     * 软删除而不是物理删除：帖子通过 pattern_id 引用图纸，要能显示「图纸已删除」而不是查不到数据；
     * 误删可以恢复；方便排查问题。
     * <p>
     * 重复删除返回 404：删除后图纸对所有人都「不存在」，和 GET 一致。服务器状态不会因为再删一次而改变，
     * 这已经满足 HTTP 对 DELETE 幂等的定义（幂等指对服务器状态的影响相同，不要求状态码相同）。
     * 并发的两个删除都通过了检查时，后一个 UPDATE 影响 0 行，忽略即可。
     */
    void delete(long patternId) {
        PatternRow row = loadForWrite(patternId);
        patternMapper.softDelete(patternId, row.userId());
        // 没有事务，不能用 AfterCommit（会抛 IllegalStateException），UPDATE 已经提交，直接移除；失败只记日志
        patternHotRank.deletePatternScore(patternId);
        evictCache(patternId);   // 同样没有事务，直接删
    }

    /** 事务提交后删除图纸的缓存，回滚时不删。只能在事务里调用（新建、保存）。 */
    private void evictCacheAfterCommit(long patternId) {
        AfterCommit.run("删除图纸 " + patternId + " 的缓存", () -> evictCache(patternId));
    }

    /**
     * 删除图纸的元数据缓存和内容缓存（计数缓存不删，靠短 TTL 刷新）。没有事务的写操作（发布、撤回、删除）在 UPDATE 之后
     * 直接调用；失败只记日志，不抛异常。
     * <p>
     * 发布、撤回、删除不改内容，也一起删内容缓存：只删元数据的话，要记住哪些操作改了什么，以后加一个写操作就容易漏；
     * 多一次内容重建的代价很小。
     */
    private void evictCache(long patternId) {
        cacheClient.evict(PATTERN_META_KEY_PREFIX + patternId, PATTERN_DATA_KEY_PREFIX + patternId);
    }

    /**
     * 加载图纸并检查写权限，供保存、发布、撤回、删除共用。
     * <ul>
     *   <li>不存在或已删除：404</li>
     *   <li>不是作者，且看不到这张图纸（别人的草稿、平台下架）：404，和 GET 一致，不暴露它的存在</li>
     *   <li>不是作者，但看得到（别人已发布的图纸）：403</li>
     * </ul>
     */
    private PatternRow loadForWrite(long patternId) {
        PatternRow row = patternMapper.selectPatternById(patternId);
        if (row == null || row.deleted() != 0) {
            throw new BizException(PatternErrorCode.PATTERN_NOT_FOUND);
        }
        if (!Objects.equals(row.userId(), UserHolder.require().id())) {
            throw new BizException(row.status() == PatternStatus.PUBLISHED
                    ? PatternErrorCode.PATTERN_FORBIDDEN
                    : PatternErrorCode.PATTERN_NOT_FOUND);
        }
        return row;
    }

    /**
     * 用色统计和采购清单，可见性同图纸详情。
     * <p>
     * 只读 pattern_color（实际用到的颜色），不读 pattern_data：统计用不到 grid，没画上去的 palette 颜色也不该进采购清单。
     */
    ColorUsageVO getColorUsage(long patternId) {
        PatternMetaRow meta = requireVisible(readMetaCache(patternId));   // 和详情共用元数据缓存

        Long id = meta.id();
        Map<Integer, Integer> counts = patternMapper.selectPatternColorsById(id).stream()
                .collect(Collectors.toMap(PatternColorRow::colorId, PatternColorRow::cnt));
        if (counts.isEmpty()) {
            // 空图纸没有用色记录，直接返回空清单
            return new ColorUsageVO(meta.beadCount(), List.of());
        }

        List<ColorVO> colors = colorService.getColorsByIds(List.copyOf(counts.keySet()));
        if (colors.size() != counts.size()) {
            // pattern_color 里的色号在色卡里查不到，说明数据坏了，不能悄悄少算
            throw new IllegalStateException("图纸 " + id + " 的用色记录中有不存在的色号，用色=" + counts.keySet()
                    + "，查到的色号=" + colors.stream().map(ColorVO::id).toList());
        }

        List<ColorUsageItem> items = new ArrayList<>(colors.size());
        for (ColorVO color : colors) {
            int count = counts.get(color.id());
            // 多备 5%，在接口里计算，不存库
            int purchase = (int) Math.ceil(count * 1.05);
            items.add(ColorUsageItem.from(color, count, purchase));
        }
        items.sort(Comparator.comparingInt(ColorUsageItem::count).reversed()
                .thenComparingInt(ColorUsageItem::colorId));
        return new ColorUsageVO(meta.beadCount(), items);
    }

    /**
     * 我的图纸：当前用户未删除的图纸，含草稿和平台下架，可按状态筛选；按 update_time 倒序。
     * 只查 pattern 表，不碰 pattern_data。
     */
    PageResult<PatternSummaryVO> listMine(PageQuery query, PatternStatus status) {
        long userId = UserHolder.require().id();
        List<PatternSummaryVO> items = patternMapper.selectMine(userId, status, query.offset(), query.size())
                .stream()
                .map(PatternSummaryVO::from)
                .toList();
        return new PageResult<>(items, patternMapper.countMine(userId, status));
    }

    /**
     * 公开列表：已发布的图纸，按首次发布时间 publish_time 倒序。
     * <p>
     * 作者信息分两步查：先查出本页图纸，再按 user_id 用一次 IN 查询批量补全，不对每张图纸单独查（避免 N+1），
     * 也不在图纸的 SQL 里 join user 表（user 表属于 user 模块）。
     */
    PageResult<PatternListItemVO> listPublished(PageQuery query) {
        List<PatternSummaryRow> rows = patternMapper.selectByStatus(PatternStatus.PUBLISHED, query.offset(), query.size());
        return new PageResult<>(toPatternListItemVOs(rows, currentUserId()), patternMapper.countByStatus(PatternStatus.PUBLISHED));
    }

    /** 公开接口里的当前用户 id，匿名为 null。 */
    private static Long currentUserId() {
        LoginUser viewer = UserHolder.get();
        return viewer == null ? null : viewer.id();
    }

    /** 详情的 favorited：匿名一律 false、不查库；登录时按主键查一次。 */
    private boolean isFavorited(Long viewerId, long patternId) {
        return viewerId != null && favoriteMapper.exists(viewerId, patternId);
    }

    /**
     * 列表的 favorited：这些图纸里当前用户收藏过哪些，一页一次查询。
     * <p>
     * 匿名和空页直接返回空集合、不查库：匿名时不能把 user_id 条件去掉（那样查的是「有没有人收藏过」）；
     * 空集合会生成非法的 {@code IN ()}。
     */
    private Set<Long> favoritedAmong(Long viewerId, Collection<Long> patternIds) {
        if (viewerId == null || patternIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(favoriteMapper.selectFavoritedPatternIds(viewerId, patternIds));
    }

    /**
     * 收藏：只能收藏已发布的图纸（包括自己的）。幂等：已收藏时返回当前状态，计数不变。
     * <p>
     * 看不到的图纸 404；自己的草稿、平台下架 409。
     * <p>
     * 事务里先插入 favorite，再给 pattern.favorites 加 1：
     * <ul>
     *     <li>以 INSERT IGNORE 的影响行数决定要不要加计数，同一用户并发收藏只加一次；</li>
     *     <li>加计数的 UPDATE 带「已发布、未删除」条件，检查之后图纸刚被撤回或删除时影响 0 行，
     *     抛 404 让插入的收藏一起回滚。</li>
     * </ul>
     *
     * @param patternId 图纸 id
     * @return 收藏结果和最新的收藏数
     */
    @Transactional
    FavoritesVO favorite(long patternId) {
        PatternRow row = patternMapper.selectPatternById(patternId);
        requireVisible(row);
        // 只能收藏已发布的图纸，草稿和平台下架的图纸不允许收藏
        if (row.status() != PatternStatus.PUBLISHED) {
            throw new BizException(PatternErrorCode.PATTERN_STATUS_INVALID, "只能收藏已发布的图纸");
        }

        long userId = UserHolder.require().id();
        int affected = favoriteMapper.insertFavorite(userId, patternId);
        if (affected == 0) {
            return new FavoritesVO(true, row.favorites());  // 已收藏，幂等返回
        }

        // 如果图纸被删除或下架，抛错后会回滚 favorite 表的插入，保证数据一致性
        if (patternMapper.incrementFavorites(patternId, PatternStatus.PUBLISHED) == 0) {
            throw new BizException(PatternErrorCode.PATTERN_NOT_FOUND);
        }

        AfterCommit.run("更新图纸 " + patternId + " 的热门分数",
                () -> patternHotRank.addOrUpdatePatternScore(patternId));
        // 重新查一遍 favorites，避免并发时返回错误的数量（比如同时有两个请求都插入成功，返回的 favorites 都是 +1）
        return new FavoritesVO(true, requireVisible(patternMapper.selectPatternById(patternId)).favorites());
    }

    /**
     * 取消收藏：不看图纸状态，撤回、下架、删除后的图纸也能取消收藏。幂等：没收藏过时，看得到就返回当前状态，看不到 404。
     * <p>
     * 事务里先删除 favorite，删掉了才给 pattern.favorites 减 1：
     * <ul>
     *     <li>以 DELETE 的影响行数决定要不要减计数，并发的重复取消只减一次；</li>
     *     <li>减计数不带状态条件，只带 favorites &gt; 0；计数已经是 0（和收藏表对不上）时照常删掉收藏，
     *     否则用户永远取消不了。</li>
     * </ul>
     *
     * @param patternId 图纸 id
     * @return 收藏结果和最新的收藏数
     */
    @Transactional
    FavoritesVO unfavorite(long patternId) {
        long userId = UserHolder.require().id();
        if (favoriteMapper.deleteFavorite(userId, patternId) == 0) {
            // 没收藏过：看得到就幂等返回当前状态；看不到（含不存在，canView 对 null 返回 false）一律 404，
            // 不能借取消收藏探测别人的草稿。收藏过的人不受这条限制，他们本来就知道这张图纸存在
            PatternRow row = patternMapper.selectPatternById(patternId);
            if (!PatternVisibility.canView(row, userId)) {
                throw new BizException(PatternErrorCode.PATTERN_NOT_FOUND);
            }
            return new FavoritesVO(false, row.favorites());
        }

        // 删掉了才减计数，不看图纸状态。影响 0 行只能是计数已经是 0、和收藏表对不上：照常取消，不能回滚，
        // 否则这条收藏永远删不掉
        if (patternMapper.decrementFavorites(patternId) == 0) {
            log.warn("取消收藏时图纸 {} 的 favorites 已经是 0，和收藏表不一致", patternId);
        }
        AfterCommit.run("更新图纸 " + patternId + " 的热门分数",
                () -> patternHotRank.addOrUpdatePatternScore(patternId));

        // UPDATE 之后再查：事务里自己改过的行读到的是改后的版本，返回的是减过之后的计数
        PatternRow row = patternMapper.selectPatternById(patternId);
        if (row == null) {
            // 图纸只做软删除，收藏指向一张从来不存在的图纸说明数据坏了
            throw new IllegalStateException("收藏指向不存在的图纸，pattern_id=" + patternId);
        }
        return new FavoritesVO(false, row.favorites());
    }

    PageResult<PatternFavoriteVO> listFavorites(PageQuery query) {
        long userId = UserHolder.require().id();
        List<PatternFavoriteRow> rows = favoriteMapper.selectFavoritesByUserId(userId, query.offset(), query.size());
        return new PageResult<>(toFavoriteVOs(rows, userId), favoriteMapper.countFavorites(userId));
    }

    /**
     * 看得到的返回完整信息，看不到的（别人的草稿、平台下架）只返回 id、state 和收藏时间。已删除的在 SQL 里已经过滤。
     * <p>
     * 可见性必须逐行用 canView 判断，不能用「查没查到作者」代替：同一个作者既有已发布、又有撤回的图纸时，
     * 作者因为前者查到了，后者也会被当成可见，把草稿的标题等字段返回出去。
     */
    private List<PatternFavoriteVO> toFavoriteVOs(List<PatternFavoriteRow> rows, long viewerId) {
        List<PatternFavoriteRow> visible = rows.stream().filter(row -> PatternVisibility.canView(row, viewerId)).toList();
        // 作者只给看得到的补全
        Map<Long, UserVO> authors = requireAuthors(visible.stream().map(PatternFavoriteRow::userId).collect(Collectors.toSet()));
        return rows.stream()
                .map(row -> PatternVisibility.canView(row, viewerId)
                        ? PatternFavoriteVO.visible(row, authors.get(row.userId()))
                        : PatternFavoriteVO.hidden(row))
                .toList();
    }

    /**
     * 批量查作者，任何一个查不到都报错：图纸的 user_id 一定来自已注册用户，查不到说明数据坏了，
     * 不能返回 author 为 null 的图纸让前端崩掉。空列表直接返回空 Map。
     */
    private Map<Long, UserVO> requireAuthors(Collection<Long> userIds) {
        Set<Long> ids = new HashSet<>(userIds);
        Map<Long, UserVO> authors = userService.getBriefByIds(ids);
        if (authors.size() != ids.size()) {
            Set<Long> missing = new HashSet<>(ids);
            missing.removeAll(authors.keySet());
            throw new IllegalStateException("图纸作者不存在，user_id=" + missing);
        }
        return authors;
    }
}
