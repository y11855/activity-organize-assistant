package com.aiapp.activityassistant.service;

import cn.hutool.core.util.RandomUtil;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.common.result.ResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * 业务实现：邮箱验证码服务（6 位数字，Redis 存 5 分钟，60 秒重发限制，校验后立即删除（一次性））。
 *
 * 通过 SMTP 发送真实邮件，发件账号由 spring.mail.username/password 配置。
 * 登录/绑定与忘记密码使用不同的 key 前缀，两类验证码互不影响。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailCodeService {

    private static final String CODE_KEY = "captcha:email:";
    private static final String LIMIT_KEY = "captcha:email:limit:";
    /** 忘记密码场景使用独立的 key 前缀，与登录/绑定验证码互不影响 */
    private static final String RESET_KEY = "captcha:reset:";
    private static final String RESET_LIMIT_KEY = "captcha:reset:limit:";
    /** 同一 IP 每小时的验证码请求次数上限，防止换邮箱持续触发发信 */
    private static final String IP_LIMIT_KEY = "captcha:ip-limit:";
    private static final int IP_LIMIT_PER_HOUR = 10;
    private static final Duration IP_LIMIT_TTL = Duration.ofHours(1);
    private static final Duration CODE_TTL = Duration.ofMinutes(5);
    private static final Duration LIMIT_TTL = Duration.ofSeconds(60);

    private final RedisService redisService;
    private final JavaMailSender mailSender;

    /** 发件邮箱 */
    @Value("${spring.mail.username}")
    private String from;

    /**
     * 发送登录/绑定邮箱验证码。
     *
     * @throws BusinessException 60 秒内重复发送或邮件发送失败时抛出
     */
    public void send(String email) {
        sendWith(CODE_KEY, LIMIT_KEY, email, "活动管家登录验证码");
    }

    /**
     * 校验登录/绑定邮箱验证码（一次性消费）。
     *
     * @throws BusinessException 验证码为空、已过期或错误时抛出
     */
    public void verify(String email, String code) {
        verifyWith(CODE_KEY, email, code);
    }

    /**
     * 发送忘记密码验证码。
     *
     * @throws BusinessException 60 秒内重复发送或邮件发送失败时抛出
     */
    public void sendReset(String email) {
        sendWith(RESET_KEY, RESET_LIMIT_KEY, email, "活动管家重置密码验证码");
    }

    /**
     * 校验忘记密码验证码（一次性消费）。
     *
     * @throws BusinessException 验证码为空、已过期或错误时抛出
     */
    public void verifyReset(String email, String code) {
        verifyWith(RESET_KEY, email, code);
    }

    /**
     * 按 IP 限流：同一 IP 每小时最多请求 {@value #IP_LIMIT_PER_HOUR} 次验证码。
     *
     * 邮箱维度已有 60 秒限制，这里补 IP 维度，避免攻击者轮换邮箱轰炸发信接口。
     *
     * @param scene 场景标识（login / reset），不同场景独立计数
     * @param ip 客户端 IP
     * @throws BusinessException 超出上限时抛出
     */
    public void checkIpLimit(String scene, String ip) {
        if (ip == null || ip.isBlank()) {
            return;
        }
        Long count = redisService.increment(IP_LIMIT_KEY + scene + ":" + ip, IP_LIMIT_TTL);
        if (count != null && count > IP_LIMIT_PER_HOUR) {
            throw new BusinessException(ResultCode.FREQUENT_OPERATION, "验证码请求过于频繁，请稍后再试");
        }
    }

    /**
     * 发送验证码的公共流程：先用 setIfAbsent 抢占频率限制，再生成验证码并发送邮件。
     */
    private void sendWith(String codeKey, String limitKey, String email, String subject) {
        String key = normalize(email);
        if (!redisService.setIfAbsent(limitKey + key, "1", LIMIT_TTL)) {
            throw new BusinessException(ResultCode.FREQUENT_OPERATION, "发送过于频繁，请 60 秒后再试");
        }
        String code = RandomUtil.randomNumbers(6);
        redisService.set(codeKey + key, code, CODE_TTL);
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(key);
            message.setSubject(subject);
            message.setText("您的验证码为 " + code + "，5 分钟内有效，请勿泄露给他人。");
            mailSender.send(message);
        } catch (Exception e) {
            // 发送失败时释放验证码与频率限制，允许用户立即重试
            redisService.delete(codeKey + key);
            redisService.delete(limitKey + key);
            log.error("邮箱验证码发送失败: {}", key, e);
            throw new BusinessException(ResultCode.SERVER_ERROR, "验证码发送失败，请稍后重试");
        }
    }

    /**
     * 校验验证码：先判断是否过期，再一次性删除（无论对错），最后比对内容。
     */
    private void verifyWith(String codeKey, String email, String code) {
        String key = normalize(email);
        if (code == null || code.isBlank()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请输入验证码");
        }
        String cached = (String) redisService.get(codeKey + key);
        if (cached == null) {
            throw new BusinessException(ResultCode.CAPTCHA_EXPIRED, "验证码已过期，请重新获取");
        }
        redisService.delete(codeKey + key);
        if (!cached.equals(code.trim())) {
            throw new BusinessException(ResultCode.CAPTCHA_INVALID, "验证码错误");
        }
    }

    /**
     * 邮箱统一转小写去空格，避免大小写导致查不到账号。
     */
    public static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }
}
