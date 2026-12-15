package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.common.result.ResultCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：图形验证码的一次性消费、过期与错误分支。
 */
@ExtendWith(MockitoExtension.class)
class CaptchaServiceTest {

    @Mock
    private RedisService redisService;

    private CaptchaService captchaService;

    @BeforeEach
    void setUp() {
        captchaService = new CaptchaService(redisService);
    }

    @Test
    void correctCaptchaIsAcceptedAndConsumed() {
        when(redisService.get("captcha:img:k1")).thenReturn("abcd");

        assertDoesNotThrow(() -> captchaService.verifyImageCaptcha("k1", " ABCD "));

        verify(redisService).delete("captcha:img:k1");
    }

    @Test
    void wrongCaptchaIsRejectedButStillConsumed() {
        when(redisService.get("captcha:img:k2")).thenReturn("abcd");

        BusinessException exception = assertThrows(BusinessException.class,
                () -> captchaService.verifyImageCaptcha("k2", "wrong"));

        assertEquals(ResultCode.CAPTCHA_INVALID.getCode(), exception.getCode());
        verify(redisService).delete("captcha:img:k2");
    }

    @Test
    void expiredCaptchaIsRejectedWithoutDelete() {
        when(redisService.get("captcha:img:k3")).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> captchaService.verifyImageCaptcha("k3", "abcd"));

        assertEquals(ResultCode.CAPTCHA_EXPIRED.getCode(), exception.getCode());
        verify(redisService, never()).delete("captcha:img:k3");
    }

    @Test
    void blankInputIsRejectedBeforeRedisLookup() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> captchaService.verifyImageCaptcha(null, "abcd"));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
        verifyNoInteractions(redisService);
    }
}
