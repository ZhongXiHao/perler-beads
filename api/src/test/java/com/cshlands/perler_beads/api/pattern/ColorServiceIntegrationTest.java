package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.jayway.jsonpath.JsonPath;

/**
 * 色卡的进程内缓存（ColorService）和 GET /bead-colors。
 * <p>
 * 期望值都从 bead_color 表按同样的条件查出来，不写死色号数量。需要「sort 和 id 顺序不同」的数据时，
 * 在一个最后回滚的事务里插入测试品牌、再 new 一个 ColorService 加载（Mapper 用的是同一个事务的连接），
 * 不改动真实的色卡。ColorMapper 用 spy，验证启动之后不再查库。
 */
@SpringBootTest
@AutoConfigureMockMvc
class ColorServiceIntegrationTest {

    private static final String TEST_BRAND = "it-color";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate tx;
    @Autowired
    private ColorService colorService;
    @MockitoSpyBean
    private ColorMapper colorMapper;

    // ---------------------------------------------------------------- GET /bead-colors

    @Test
    void withoutSeriesReturnsWholeBrandInSortOrder() throws Exception {
        // series 不传时不筛选。之前把 null 也当成一个系列去比较，结果是空列表，新建、保存图纸全部 400
        List<String> expected = jdbc.queryForList(
                "SELECT code FROM bead_color WHERE brand = 'MARD' ORDER BY sort, id", String.class);
        assertThat(expected).isNotEmpty();

        assertThat(codes("/bead-colors?brand=MARD")).containsExactlyElementsOf(expected);
    }

    @Test
    void seriesFiltersWithinBrand() throws Exception {
        for (int series : new int[]{1, 2}) {
            List<String> expected = jdbc.queryForList(
                    "SELECT code FROM bead_color WHERE brand = 'MARD' AND series = ? ORDER BY sort, id",
                    String.class, series);
            assertThat(expected).isNotEmpty();

            assertThat(codes("/bead-colors?brand=MARD&series=" + series)).containsExactlyElementsOf(expected);
        }
    }

    @Test
    void unknownBrandAndUnknownSeriesReturnEmptyList() throws Exception {
        assertThat(codes("/bead-colors?brand=NOPE")).isEmpty();
        assertThat(codes("/bead-colors?brand=MARD&series=99")).isEmpty();
    }

    @Test
    void brandIsCaseSensitive() throws Exception {
        // 以前在 MySQL 里比较（排序规则不区分大小写），mard 也能查到；现在在 Java 里精确匹配
        assertThat(codes("/bead-colors?brand=mard")).isEmpty();
    }

    @Test
    void responseFieldsMatchTable() throws Exception {
        String body = mvc.perform(get("/bead-colors?brand=MARD&series=1"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Integer id = JsonPath.read(body, "$[0].id");
        var row = jdbc.queryForMap("SELECT code, hex, is_dark, series FROM bead_color WHERE id = ?", id);

        assertThat((String) JsonPath.read(body, "$[0].code")).isEqualTo(row.get("code"));
        assertThat((String) JsonPath.read(body, "$[0].hex")).isEqualTo(row.get("hex"));
        assertThat((Boolean) JsonPath.read(body, "$[0].isDark")).isEqualTo(((Number) row.get("is_dark")).intValue() == 1);
        assertThat((Integer) JsonPath.read(body, "$[0].series")).isEqualTo(((Number) row.get("series")).intValue());
        assertThat(JsonPath.<Map<String, Object>>read(body, "$[0]")).containsOnlyKeys("id", "code", "hex", "isDark", "series");
    }

    @Test
    void doesNotQueryDatabaseAfterStartup() throws Exception {
        // 构造时加载过一次（spy 记下的那次调用），之后的读取都不碰 Mapper
        clearInvocations(colorMapper);

        mvc.perform(get("/bead-colors?brand=MARD")).andExpect(status().isOk());
        mvc.perform(get("/bead-colors?brand=MARD&series=1")).andExpect(status().isOk());
        colorService.getColorsByIds(List.of(1, 2, 3));

        verifyNoInteractions(colorMapper);
    }

    // ---------------------------------------------------------------- getColorsByIds

    @Test
    void getColorsByIdsKeepsInputOrderAndSkipsUnknownIds() {
        List<Integer> ids = jdbc.queryForList(
                "SELECT id FROM bead_color WHERE brand = 'MARD' ORDER BY sort DESC, id DESC LIMIT 3", Integer.class);

        List<Integer> withUnknown = List.of(ids.get(0), 999_999_999, ids.get(1), ids.get(2));
        assertThat(colorService.getColorsByIds(withUnknown)).extracting(ColorVO::id)
                .containsExactlyElementsOf(ids);   // 顺序同传入，没有 null
        assertThat(colorService.getColorsByIds(List.of())).isEmpty();
    }

    // ---------------------------------------------------------------- 加载

    @Test
    void loadingOrdersBySortNotByIdAndGroupsByBrand() {
        // 真实色卡里 id 和 sort 恰好一致，看不出按什么排；插入 sort 与 id 顺序相反的测试品牌，事务最后回滚
        tx.executeWithoutResult(status -> {
            insertColor("C", 1, 9);   // 先插入的 id 小，但 sort 最大
            insertColor("B", 2, 8);
            insertColor("A", 1, 7);
            ColorService fresh = new ColorService(colorMapper);

            assertThat(fresh.getColors(TEST_BRAND, null)).extracting(ColorVO::code).containsExactly("A", "B", "C");
            assertThat(fresh.getColors(TEST_BRAND, 1)).extracting(ColorVO::code).containsExactly("A", "C");
            // 别的品牌不受影响
            assertThat(fresh.getColors("MARD", null)).hasSameSizeAs(colorService.getColors("MARD", null));
            status.setRollbackOnly();
        });

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bead_color WHERE brand = ?", Integer.class, TEST_BRAND))
                .isZero();
    }

    @Test
    void returnedListsAreImmutable() {
        // 缓存的列表直接返回给调用方，调用方改了会影响后面所有请求
        List<ColorVO> colors = colorService.getColors("MARD", null);
        assertThat(colors).isNotEmpty();

        assertThatThrownBy(() -> colors.remove(0))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    // ---------------------------------------------------------------- 工具方法

    private void insertColor(String code, int series, int sort) {
        jdbc.update("INSERT INTO bead_color (brand, code, hex, is_dark, series, sort) VALUES (?, ?, '#000000', 1, ?, ?)",
                TEST_BRAND, code, series, sort);
    }

    private List<String> codes(String url) throws Exception {
        String body = mvc.perform(get(url))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$[*].code");
    }
}
