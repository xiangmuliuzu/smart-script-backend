package com.smartscript.platform.content.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import com.smartscript.platform.content.dto.AppPageResult;

/**
 * 图库素材接口要能分页：返回 {total, list} 信封，且 total 的口径必须和列表的
 * 「三视角齐全」过滤一致，否则页码偏多、末页翻出空页。
 */
class GalleryAssetPageTest
{
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp()
    {
        jdbc = mock(JdbcTemplate.class);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", 12L);
        row.put("name", "阿澜");
        row.put("style", "2d");
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(9L);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(row));
    }

    @Test
    @DisplayName("返回分页信封：total 与当前页列表分开下发")
    void returnsPagedEnvelope()
    {
        GalleryAssetService service = new GalleryAssetService(jdbc);
        AppPageResult<Map<String, Object>> page = service.listCharacterAssets("2d", "澜", 2, 12);

        assertEquals(9L, page.getTotal());
        assertEquals(1, page.getList().size());
        assertEquals("阿澜", page.getList().get(0).get("name"));
    }

    @Test
    @DisplayName("计数 SQL 带三视角齐全的 HAVING，与列表口径一致")
    void countQueryUsesSameCompletenessFilter()
    {
        GalleryAssetService service = new GalleryAssetService(jdbc);
        service.listCharacterAssets("2d", "澜", 3, 12);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(sql.capture(), eq(Long.class), any(Object[].class));
        assertTrue(sql.getValue().contains("HAVING COUNT(DISTINCT v.angle) = 3"),
                "计数必须复用列表的齐全口径：" + sql.getValue());

        ArgumentCaptor<String> pageSql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(pageSql.capture(), any(Object[].class));
        assertTrue(pageSql.getValue().contains("LIMIT ? OFFSET ?"), "分页必须真的下推到 SQL");

        // 第 3 页 × 每页 12 条 → OFFSET 24，且筛选参数按 where 顺序排在 LIMIT/OFFSET 之前
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).queryForList(anyString(), args.capture());
        assertEquals(List.of("澜", "2d", 12, 24), List.of(args.getValue()));
    }

    @Test
    @DisplayName("空风格与空关键词不绑定筛选参数；每页条数封顶 100")
    void blankFiltersAreIgnored()
    {
        GalleryAssetService service = new GalleryAssetService(jdbc);
        service.listCharacterAssets("", "  ", 1, 500);

        ArgumentCaptor<Object[]> countArgs = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).queryForObject(anyString(), eq(Long.class), countArgs.capture());
        assertEquals(0, countArgs.getValue().length, "空筛选不应绑定参数");

        ArgumentCaptor<Object[]> pageArgs = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).queryForList(anyString(), pageArgs.capture());
        assertEquals(List.of(100, 0), List.of(pageArgs.getValue()), "每页条数按 100 封顶");
    }

    @Test
    @DisplayName("非法风格直接拒绝，不放行到 SQL")
    void rejectsUnknownStyle()
    {
        GalleryAssetService service = new GalleryAssetService(jdbc);
        assertThrows(IllegalArgumentException.class,
                () -> service.listCharacterAssets("watercolor", "", 1, 12));
    }
}
