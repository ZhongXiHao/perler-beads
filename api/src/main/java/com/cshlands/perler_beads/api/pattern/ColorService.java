package com.cshlands.perler_beads.api.pattern;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 色卡，整表放在进程内存里。
 * <p>
 * bead_color 只有几百行，只通过 db/init 的 SQL 改，运行时没有写接口：放在进程内连 Redis 的往返都省了，
 * 也没有穿透、击穿的问题。代价是改了色卡要重启。
 * <p>
 * 在构造函数里加载、赋给 final 字段，不放在 ApplicationRunner 里：
 * <ul>
 *     <li>构造函数在 Spring 创建 bean 时执行，早于 Tomcat 开始接收请求；ApplicationRunner 在那之后才执行，
 *     启动后的头几个请求会读到 null（复现过）。</li>
 *     <li>final 字段在构造完成后对所有线程可见，不需要 volatile。两份数据都是不可变集合，调用方改不了。</li>
 * </ul>
 * 查不到库（比如 MySQL 没启动）时应用启动失败，和其他依赖数据库的 bean 一样。
 */
@Service
class ColorService {
    /** 品牌 → 该品牌的色号，按 sort 排好。 */
    private final Map<String, List<ColorVO>> colorsByBrand;
    private final Map<Integer, ColorVO> colorsById;

    ColorService(ColorMapper colorMapper) {
        Map<String, List<ColorVO>> byBrand = new HashMap<>();
        Map<Integer, ColorVO> byId = new HashMap<>();
        // SQL 已按 brand、sort、id 排序，按顺序追加，每个品牌的列表就是排好的
        for (ColorRow row : colorMapper.selectAll()) {
            ColorVO color = ColorVO.fromRow(row);
            byBrand.computeIfAbsent(row.brand(), brand -> new ArrayList<>()).add(color);
            byId.put(color.id(), color);
        }
        Map<String, List<ColorVO>> frozen = new HashMap<>();
        byBrand.forEach((brand, colors) -> frozen.put(brand, List.copyOf(colors)));
        this.colorsByBrand = Map.copyOf(frozen);
        this.colorsById = Map.copyOf(byId);
    }

    /**
     * 某个品牌的色号，按 sort 排序。
     *
     * @param brand  品牌名，区分大小写；不存在的品牌返回空列表
     * @param series 为 null 时不按系列筛选（返回全部），否则只返回这个系列
     */
    List<ColorVO> getColors(String brand, Integer series) {
        // Map.copyOf 得到的 Map 不接受 null 键，get(null) 会抛 NullPointerException
        List<ColorVO> colors = brand == null ? List.of() : colorsByBrand.getOrDefault(brand, List.of());
        if (series == null) {
            return colors;
        }
        return colors.stream().filter(color -> series.equals(color.series())).toList();
    }

    /**
     * 按 id 取色号，结果的顺序和传入的顺序一致。
     * <p>
     * 查不到的 id 不放进结果（也不放 null），调用方比较数量就能发现有色号不存在。
     */
    List<ColorVO> getColorsByIds(Collection<Integer> colorIds) {
        return colorIds.stream()
                .filter(Objects::nonNull)
                .map(colorsById::get)
                .filter(Objects::nonNull)
                .toList();
    }
}
