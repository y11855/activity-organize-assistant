package com.aiapp.activityassistant.common.utils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/**
 * search_after 游标编解码。
 *
 * <p>ES 返回的 sort values 是 Object 列表（当前为 [_score, sortId]），
 * 直接放进 URL 不方便；这里统一序列化为 JSON 后再做 Base64URL 编码。
 * 前端只负责原样回传游标，不解析其内容。</p>
 */
public final class SearchAfterCodec {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final TypeReference<List<Object>> LIST_TYPE = new TypeReference<>() {
    };

    private SearchAfterCodec() {
    }

    /**
     * 将 ES sort values 编成可回传的游标。
     */
    public static String encode(List<Object> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        try {
            byte[] json = OBJECT_MAPPER.writeValueAsBytes(values);
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("搜索游标编码失败", e);
        }
    }

    /**
     * 将游标解回 ES sort values；为空或非法时返回 null。
     */
    public static List<Object> decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            byte[] json = Base64.getUrlDecoder().decode(cursor.trim());
            return OBJECT_MAPPER.readValue(new String(json, StandardCharsets.UTF_8), LIST_TYPE);
        } catch (IllegalArgumentException | JsonProcessingException e) {
            return null;
        }
    }
}
