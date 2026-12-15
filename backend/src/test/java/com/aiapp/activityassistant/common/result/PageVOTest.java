package com.aiapp.activityassistant.common.result;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：分页响应默认值、工厂与游标字段。
 */
class PageVOTest {

    @Test
    @DisplayName("默认分页为空页且 page=1/size=10")
    void defaultPageIsEmpty() {
        PageVO<String> page = new PageVO<>();

        assertTrue(page.getRecords().isEmpty());
        assertEquals(0, page.getTotal());
        assertEquals(1, page.getPage());
        assertEquals(10, page.getSize());
        assertNull(page.getSearchAfter());
    }

    @Test
    @DisplayName("静态工厂收拢分页字段，空记录归一为空列表")
    void factoryNormalizesFields() {
        PageVO<String> page = PageVO.of(null, 12L, 2L, 5L);

        assertTrue(page.getRecords().isEmpty());
        assertEquals(12, page.getTotal());
        assertEquals(2, page.getPage());
        assertEquals(5, page.getSize());

        PageVO<String> nonEmpty = PageVO.of(List.of("a"), 1L, 1L, 10L);
        assertEquals(List.of("a"), nonEmpty.getRecords());
        nonEmpty.setSearchAfter("cursor-1");
        assertEquals("cursor-1", nonEmpty.getSearchAfter());
    }
}
