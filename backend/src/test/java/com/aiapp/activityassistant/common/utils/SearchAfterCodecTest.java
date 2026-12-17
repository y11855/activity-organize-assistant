package com.aiapp.activityassistant.common.utils;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 单元测试：search_after 游标编解码。
 */
class SearchAfterCodecTest {

    @Test
    void encodesAndDecodesScoreAndSortId() {
        List<Object> values = List.of(1.5, "10");

        String cursor = SearchAfterCodec.encode(values);

        assertEquals(values, SearchAfterCodec.decode(cursor));
    }

    @Test
    void emptyValuesEncodeToNull() {
        assertNull(SearchAfterCodec.encode(List.of()));
        assertNull(SearchAfterCodec.encode(null));
    }

    @Test
    void invalidCursorDecodesToNull() {
        assertNull(SearchAfterCodec.decode("not-base64"));
        assertNull(SearchAfterCodec.decode(" "));
        assertNull(SearchAfterCodec.decode(null));
    }
}
