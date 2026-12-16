package com.example.demo.demos.web.common;

/**
 * 业务异常
 *
 * 用法（Service 层主动抛出）：
 * <pre>
 *   if (model == null) {
 *       throw new BusinessException(ResultCode.NOT_FOUND, "模型不存在");
 *   }
 *   if (ollamaTimeout) {
 *       throw new BusinessException(ResultCode.OLLAMA_TIMEOUT);
 *   }
 * </pre>
 *
 * 全局异常处理器（GlobalExceptionHandler）会捕获并转成：
 *   { "code": 404, "msg": "模型不存在", "data": null }
 */
public class BusinessException extends RuntimeException {

    private final int code;

    public BusinessException(ResultCode rc) {
        super(rc.getMsg());
        this.code = rc.getCode();
    }

    public BusinessException(ResultCode rc, String msg) {
        super(msg);
        this.code = rc.getCode();
    }

    public BusinessException(int code, String msg) {
        super(msg);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}