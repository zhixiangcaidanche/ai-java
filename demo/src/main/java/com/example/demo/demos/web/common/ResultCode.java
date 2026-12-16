package com.example.demo.demos.web.common;

/**
 * 业务状态码枚举
 *
 * 规则：
 * - 200 段：成功
 * - 400 段：客户端错误（参数/权限/资源）
 * - 500 段：服务端错误（5xxx 区分业务子系统，方便前端统一处理）
 */
public enum ResultCode {

    SUCCESS(200, "成功"),

    BAD_REQUEST(400, "参数错误"),
    UNAUTHORIZED(401, "未登录"),
    FORBIDDEN(403, "无权限"),
    NOT_FOUND(404, "资源不存在"),

    INTERNAL_ERROR(500, "服务器内部异常"),
    OLLAMA_ERROR(5001, "Ollama 调用失败"),
    OLLAMA_TIMEOUT(5002, "Ollama 调用超时"),
    WS_ERROR(5003, "WebSocket 连接异常"),
    CONFIG_ERROR(5004, "配置加载失败");

    private final int code;
    private final String msg;

    ResultCode(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }

    public int getCode() {
        return code;
    }

    public String getMsg() {
        return msg;
    }
}