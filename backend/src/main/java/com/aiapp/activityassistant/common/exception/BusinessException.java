package com.aiapp.activityassistant.common.exception;

import com.aiapp.activityassistant.common.result.ResultCode;
import lombok.Getter;

/**
 * 业务异常：封装业务错误码与提示信息，由 GlobalExceptionHandler 统一转换为响应。
 *
 * <p>业务层只需抛出该异常，无需自行组装 {@code Result} 或指定 HTTP 状态码；
 * 状态码由 {@link ResultCode#toHttpStatus(Integer)} 按 code 反查。</p>
 */
@Getter
public class BusinessException extends RuntimeException {

    /** 业务错误码，对应 {@link ResultCode} */
    private final Integer code;

    /** 使用枚举默认提示文案 */
    public BusinessException(ResultCode resultCode) {
        super(resultCode.getMessage());
        this.code = resultCode.getCode();
    }

    /** 覆盖默认文案，用于拼接具体字段、数量等动态信息 */
    public BusinessException(ResultCode resultCode, String message) {
        super(message);
        this.code = resultCode.getCode();
    }
}
