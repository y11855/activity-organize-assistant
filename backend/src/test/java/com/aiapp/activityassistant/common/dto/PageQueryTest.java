package com.aiapp.activityassistant.common.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 单元测试：分页参数的合法值兜底与上限裁剪。
 */
class PageQueryTest {

    @Test
    @DisplayName("默认第一页、每页 10 条")
    void defaultsAreOneAndTen() {
        PageQuery query = new PageQuery();

        assertEquals(1L, query.getPage());
        assertEquals(10L, query.getSize());
    }

    @Test
    @DisplayName("非法页大小回退默认值，超过上限时裁剪为 100")
    void invalidValuesAreClamped() {
        PageQuery query = new PageQuery();

        query.setPage(null);
        assertEquals(1L, query.getPage());
        query.setPage(0L);
        assertEquals(1L, query.getPage());
        query.setPage(-5L);
        assertEquals(1L, query.getPage());
        query.setPage(3L);
        assertEquals(3L, query.getPage());

        query.setSize(null);
        assertEquals(10L, query.getSize());
        query.setSize(0L);
        assertEquals(10L, query.getSize());
        query.setSize(-1L);
        assertEquals(10L, query.getSize());
        query.setSize(50L);
        assertEquals(50L, query.getSize());
        query.setSize(101L);
        assertEquals(100L, query.getSize());
        query.setSize(100L);
        assertEquals(100L, query.getSize());
    }
}
