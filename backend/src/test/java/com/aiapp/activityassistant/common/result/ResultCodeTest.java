package com.aiapp.activityassistant.common.result;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 单元测试：业务码到 HTTP 状态码的映射与未知码兜底。
 */
class ResultCodeTest {

    @Test
    @DisplayName("已定义业务码映射到对应 HTTP 状态")
    void knownCodeMapsToHttpStatus() {
        assertEquals(HttpStatus.OK, ResultCode.toHttpStatus(200));
        assertEquals(HttpStatus.CONFLICT, ResultCode.toHttpStatus(1010));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ResultCode.toHttpStatus(1006));
    }

    @Test
    @DisplayName("空业务码和未知业务码都回退为 500")
    void nullAndUnknownCodesFallBackToServerError() {
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ResultCode.toHttpStatus(null));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ResultCode.toHttpStatus(999999));
    }
}
