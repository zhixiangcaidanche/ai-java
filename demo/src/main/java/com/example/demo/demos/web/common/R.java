package com.example.demo.demos.web.common;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 全局统一返回封装
 *
 * 用法：
 * <pre>
 *   return R.ok(userList);                    // 成功，带数据
 *   return R.ok();                            // 成功，无数据
 *   return R.fail("用户不存在");               // 失败，用默认 500
 *   return R.fail(ResultCode.NOT_FOUND, "..."); // 失败，指定业务码
 * </pre>
 *
 * 字段为 null 时不序列化（前端拿到更干净的 JSON）
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class R<T> {

    private int code;
    private String msg;
    private T data;

    public R() {
    }

    public R(int code, String msg, T data) {
        this.code = code;
        this.msg = msg;
        this.data = data;
    }

    // ============ 成功 ============

    public static <T> R<T> ok(T data) {
        return new R<>(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMsg(), data);
    }

    public static <T> R<T> ok() {
        return ok(null);
    }

    // ============ 失败 ============

    public static <T> R<T> fail(String msg) {
        return new R<>(ResultCode.INTERNAL_ERROR.getCode(), msg, null);
    }

    public static <T> R<T> fail(ResultCode rc) {
        return new R<>(rc.getCode(), rc.getMsg(), null);
    }

    public static <T> R<T> fail(ResultCode rc, String msg) {
        return new R<>(rc.getCode(), msg, null);
    }

    public static <T> R<T> fail(int code, String msg) {
        return new R<>(code, msg, null);
    }

    // ============ getter / setter ============

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMsg() {
        return msg;
    }

    public void setMsg(String msg) {
        this.msg = msg;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }
}