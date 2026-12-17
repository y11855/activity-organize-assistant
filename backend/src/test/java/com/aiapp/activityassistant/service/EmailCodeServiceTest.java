package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.common.result.ResultCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：邮箱验证码的限流、发送、一次性校验与失败回滚。
 */
@ExtendWith(MockitoExtension.class)
class EmailCodeServiceTest {

    @Mock
    private RedisService redisService;
    @Mock
    private JavaMailSender mailSender;

    private EmailCodeService service;

    @BeforeEach
    void setUp() {
        service = new EmailCodeService(redisService, mailSender);
        ReflectionTestUtils.setField(service, "from", "from@example.com");
    }

    @Test
    @DisplayName("发送验证码会占频次锁、存 6 位码并发送邮件")
    void sendStoresCodeAndSendsMail() {
        when(redisService.setIfAbsent("captcha:email:limit:test@example.com", "1",
                Duration.ofSeconds(60))).thenReturn(true);

        service.send(" Test@Example.com ");

        ArgumentCaptor<Object> codeCaptor = ArgumentCaptor.forClass(Object.class);
        verify(redisService).set(eq("captcha:email:test@example.com"), codeCaptor.capture(),
                eq(Duration.ofMinutes(5)));
        String code = String.valueOf(codeCaptor.getValue());
        assertEquals(6, code.length());

        ArgumentCaptor<SimpleMailMessage> mailCaptor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(mailCaptor.capture());
        SimpleMailMessage mail = mailCaptor.getValue();
        assertEquals("from@example.com", mail.getFrom());
        assertEquals("test@example.com", mail.getTo()[0]);
        assertTrue(mail.getText().contains(code));
    }

    @Test
    @DisplayName("60 秒内重复发送被拒绝")
    void sendTwiceWithinLimitIsRejected() {
        when(redisService.setIfAbsent(anyString(), eq("1"), eq(Duration.ofSeconds(60))))
                .thenReturn(false);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.send("test@example.com"));

        assertEquals(ResultCode.FREQUENT_OPERATION.getCode(), exception.getCode());
        verifyNoInteractions(mailSender);
    }

    @Test
    @DisplayName("邮件发送失败会回滚验证码与频次锁")
    void sendFailureRollsBackRedisKeys() {
        when(redisService.setIfAbsent(anyString(), eq("1"), any())).thenReturn(true);
        doThrow(new RuntimeException("smtp down")).when(mailSender).send(any(SimpleMailMessage.class));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.send("test@example.com"));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
        verify(redisService).delete("captcha:email:test@example.com");
        verify(redisService).delete("captcha:email:limit:test@example.com");
    }

    @Test
    @DisplayName("验证码校验成功后一次性删除")
    void verifyCodeConsumesIt() {
        when(redisService.get("captcha:email:a@b.com")).thenReturn("123456");

        service.verify("A@B.com", " 123456 ");

        verify(redisService).delete("captcha:email:a@b.com");
    }

    @Test
    @DisplayName("验证码错误也会删除，避免被重复尝试")
    void verifyWrongCodeStillDeletes() {
        when(redisService.get("captcha:email:a@b.com")).thenReturn("123456");

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.verify("a@b.com", "000000"));

        assertEquals(ResultCode.CAPTCHA_INVALID.getCode(), exception.getCode());
        verify(redisService).delete("captcha:email:a@b.com");
    }

    @Test
    @DisplayName("验证码过期时抛过期错误且不删除 key")
    void verifyExpiredCode() {
        when(redisService.get("captcha:email:a@b.com")).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.verify("a@b.com", "123456"));

        assertEquals(ResultCode.CAPTCHA_EXPIRED.getCode(), exception.getCode());
        verify(redisService, never()).delete("captcha:email:a@b.com");
    }

    @Test
    @DisplayName("同 IP 每小时超过 10 次验证码请求会被限流")
    void ipLimitRejectsOverLimit() {
        when(redisService.increment("captcha:ip-limit:login:1.2.3.4", Duration.ofHours(1)))
                .thenReturn(11L);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.checkIpLimit("login", "1.2.3.4"));

        assertEquals(ResultCode.FREQUENT_OPERATION.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("空 IP 不限流，邮箱统一归一化为小写去空格")
    void blankIpIsIgnoredAndEmailIsNormalized() {
        service.checkIpLimit("login", " ");

        assertEquals("a@b.com", EmailCodeService.normalize(" A@B.COM "));
        assertEquals("", EmailCodeService.normalize(null));
        verifyNoInteractions(redisService);
    }

    @Test
    @DisplayName("忘记密码验证码写入独立 key 并发送邮件")
    void sendResetStoresResetCode() {
        when(redisService.setIfAbsent("captcha:reset:limit:a@b.com", "1",
                Duration.ofSeconds(60))).thenReturn(true);

        service.sendReset(" A@B.COM ");

        verify(redisService).set(eq("captcha:reset:a@b.com"), anyString(), eq(Duration.ofMinutes(5)));
        verify(mailSender).send(any(SimpleMailMessage.class));
    }

    @Test
    @DisplayName("忘记密码验证码校验成功后删除独立 key")
    void verifyResetConsumesCode() {
        when(redisService.get("captcha:reset:a@b.com")).thenReturn("123456");

        service.verifyReset("a@b.com", "123456");

        verify(redisService).delete("captcha:reset:a@b.com");
    }

    @Test
    @DisplayName("校验验证码时空白验证码直接报参数错误")
    void verifyRejectsBlankCode() {
        BusinessException nullCode = assertThrows(BusinessException.class,
                () -> service.verify("a@b.com", null));
        BusinessException blankCode = assertThrows(BusinessException.class,
                () -> service.verify("a@b.com", "   "));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), nullCode.getCode());
        assertEquals(ResultCode.PARAM_ERROR.getCode(), blankCode.getCode());
        verify(redisService, never()).get("captcha:email:a@b.com");
    }

    @Test
    @DisplayName("IP 计数器未返回结果时不触发限流")
    void nullIpCounterIsTolerated() {
        when(redisService.increment("captcha:ip-limit:login:1.2.3.4", Duration.ofHours(1)))
                .thenReturn(null);

        service.checkIpLimit("login", "1.2.3.4");

        verify(redisService).increment("captcha:ip-limit:login:1.2.3.4", Duration.ofHours(1));
    }
}
