package com.aiapp.activityassistant.common.result;

import lombok.Data;

import java.io.Serializable;

/**
 * 统一响应封装：所有接口返回的通用结构（code / message / data / timestamp）。
 *
 * <p>业务成功与否只看 code，HTTP 状态码由 GlobalExceptionHandler 按 {@link ResultCode} 同步设置；
 * 实例只通过下面的静态工厂创建，避免各处手写 code 造成口径不一致。</p>
 */
@Data
public class Result<T> implements Serializable {

    /** 业务码，取值见 {@link ResultCode} */
    private Integer code;
    /** 提示文案：成功为「操作成功」，失败为具体原因 */
    private String message;
    /** 业务数据：无返回值时为 null */
    private T data;
    /** 服务端时间戳（毫秒），便于前端与日志对齐时间 */
    private Long timestamp;

    private Result(Integer code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.timestamp = System.currentTimeMillis();
    }

    /** 成功响应（无数据），用于删除、更新等只关心结果的接口 */
    public static <T> Result<T> success() {
        return new Result<>(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), null);
    }

    /** 成功响应并携带业务数据 */
    public static <T> Result<T> success(T data) {
        return new Result<>(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), data);
    }

    /** 按枚举返回失败响应，提示文案取枚举默认值 */
    public static <T> Result<T> fail(ResultCode resultCode) {
        return new Result<>(resultCode.getCode(), resultCode.getMessage(), null);
    }

    /** 自定义业务码与提示文案的失败响应，用于需要拼接具体字段等动态信息的场景 */
    public static <T> Result<T> fail(Integer code, String message) {
        return new Result<>(code, message, null);
    }
}
