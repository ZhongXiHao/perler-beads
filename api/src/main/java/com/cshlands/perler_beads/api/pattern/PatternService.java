package com.cshlands.perler_beads.api.pattern;

import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.common.auth.UserHolder;
import com.cshlands.perler_beads.api.common.exception.BizException;
import com.cshlands.perler_beads.api.user.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
class PatternService {
    private final ColorService colorService;
    private final PatternMapper patternMapper;
    private final UserService userService;
    private final JsonMapper jsonMapper;

    private static final TypeReference<List<Integer>> PALETTE_TYPE = new TypeReference<>() {
    };

    PatternVO getDetail(Long patternId) {
        PatternRow row = patternMapper.selectPatternById(patternId);
        if (row == null || row.deleted() != 0) {
            throw new BizException(PatternErrorCode.PATTERN_NOT_FOUND);
        }

        // 图纸可见性
        LoginUser viewer = UserHolder.get();   // 公开接口，可能为 null
        boolean isAuthor = viewer != null && Objects.equals(viewer.id(), row.userId());
        if (row.status() != PatternStatus.PUBLISHED && !isAuthor) {
            throw new BizException(PatternErrorCode.PATTERN_NOT_FOUND);
        }

        Long id = row.id();
        PatternDataRow patternDataRow = patternMapper.selectPatternDataById(id);
        if (patternDataRow == null) {
            // pattern 和 pattern_data 在同一个事务里写入，查不到说明数据本身坏了，不是客户端的错
            throw new IllegalStateException("图纸 " + id + " 缺少 pattern_data");
        }
        // 将 JSON 字符串解析成 List<Integer>，比如 "[142, 190]" -> List.of(142, 190)
        String palette = patternDataRow.palette();
        List<Integer> paletteList;
        try {
            paletteList = jsonMapper.readValue(palette, PALETTE_TYPE);
        } catch (JacksonException e) {
            throw new IllegalStateException("图纸 " + id + " 的调色板 JSON 解析失败，palette=" + palette, e);
        }

        // 保存时已校验 palette 不重复，所以查到的色号数量和 palette 长度一致，才说明每个 id 都查到了
        Map<Integer, ColorVO> byId = colorService.getColorsByIds(paletteList).stream()
                .collect(Collectors.toMap(ColorVO::id, c -> c));
        if (byId.size() != paletteList.size()) {
            throw new IllegalStateException("图纸 " + id + " 的调色板中有不存在的色号，palette=" + palette
                    + "，查到的色号=" + byId.keySet());
        }
        // 必须按 palette 原顺序排列：前端用 palette[v - 1] 取格子颜色
        List<ColorVO> colors = paletteList.stream().map(byId::get).toList();

        return PatternVO.fromPattern(row, patternDataRow, colors, userService.getUserById(row.userId()));
    }

    @Transactional
    PatternVO create(NewPatternRequest request) {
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
        // TODO: 后期加上 Redis 缓存，避免频繁查询数据库
        Set<Integer> colorSet = colorService.getColors(brand, null).stream().map(ColorVO::id).collect(Collectors.toSet());
        if (colorSet.isEmpty()) {
            throw new BizException(PatternErrorCode.PATTERN_PALETTE_INVALID, "品牌不存在或没有颜色");
        }

        // 1~255 个不重复的色号 id，都存在且属于 brand
        Set<Integer> seen = new HashSet<>(palette.size());
        for (Integer colorId : palette) {
            if (!colorSet.contains(colorId)) {
                throw new BizException(PatternErrorCode.PATTERN_PALETTE_INVALID, "调色板中包含不存在的颜色 id " + colorId + "，或不属于品牌 " + brand);
            }
            if (!seen.add(colorId)) {
                throw new BizException(PatternErrorCode.PATTERN_PALETTE_INVALID, "调色板中包含重复的颜色 id " + colorId);
            }
        }

        int beadCount = grid.length - counts[0]; // 非空格子数量
        List<PatternColor> usages = new ArrayList<>();
        for (int v = 1; v < counts.length; v++) {
            if (counts[v] > 0) {
                usages.add(new PatternColor(palette.get(v - 1), counts[v]));  // (colorId, cnt)
            }
        }
        int colorCount = usages.size();

        NewPattern pattern = NewPattern.fromRequest(request, UserHolder.require().id(), beadCount, colorCount);
        // List<Integer> 序列化不会失败；Jackson 3 的异常都是非受检的，不需要 try/catch
        String paletteJson = jsonMapper.writeValueAsString(palette);

        patternMapper.insert(pattern);
        patternMapper.insertData(pattern.getId(), paletteJson, grid);
        if (!usages.isEmpty()) {
            patternMapper.insertColors(pattern.getId(), usages);
        }


        return getDetail(pattern.getId());
    }
}
