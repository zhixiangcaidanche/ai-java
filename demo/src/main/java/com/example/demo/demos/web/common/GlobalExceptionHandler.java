package com.example.demo.demos.web.common;

import com.example.demo.demos.web.common.BusinessException;
import com.example.demo.demos.web.common.R;
import com.example.demo.demos.web.common.ResultCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j // ← Lombok 自动生成 private static final Logger log
@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(BusinessException.class)  // 你自定义的业务异常
    public R<Void> handleBusiness(BusinessException e) {
        return R.fail(e.getCode(), e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public R<Void> handleException(Exception e) {
        log.error("系统异常", e);
        return R.fail(ResultCode.INTERNAL_ERROR, "系统开了小差");
    }
}
