package com.aiapp.activityassistant.common.aspect;

import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

/**
 * Service 层耗时监控切面。
 *
 * 切点为 {@code service.impl} 包下的全部方法：进入前记时间，结束后算耗时。
 * 超过阈值打 WARN，其余打 DEBUG，用于把接口总耗时拆解到具体业务方法上。
 *
 * 异常原样向外抛出，不吞、不改返回值，对业务零影响。
 */
@Slf4j
@Aspect
@Component
public class ServiceMonitorAspect {

    /** 慢方法阈值（毫秒），超过则打 WARN */
    private static final long SLOW_THRESHOLD = 500L;

    /**
     * 环绕通知：统计单个 Service 方法耗时。
     *
     * 使用 try-finally 而非 try-catch，保证方法抛异常时耗时依然被记录，
     * 同时异常继续向上传播，交由全局异常处理器处理。
     */
    @Around("execution(* com.aiapp.activityassistant.service.impl..*(..))")
    public Object monitor(ProceedingJoinPoint joinPoint) throws Throwable {
        long start = System.currentTimeMillis();
        try {
            return joinPoint.proceed();
        } finally {
            long cost = System.currentTimeMillis() - start;
            String method = joinPoint.getSignature().getDeclaringType().getSimpleName()
                    + "." + joinPoint.getSignature().getName();
            if (cost >= SLOW_THRESHOLD) {
                log.warn("慢方法 {} 耗时 {}ms", method, cost);
            } else {
                log.debug("方法 {} 耗时 {}ms", method, cost);
            }
        }
    }
}
