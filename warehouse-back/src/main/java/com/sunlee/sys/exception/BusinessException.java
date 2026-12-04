package com.sunlee.sys.exception;

/**
 * 业务异常：用于表达可预期的、需要返回给前端的业务校验失败（如库存不足、记录不存在等）。
 * 继承 RuntimeException，确保事务注解能在异常抛出时正确回滚。
 */
public class BusinessException extends RuntimeException {

    public BusinessException(String message) {
        super(message);
    }

    public BusinessException(String message, Throwable cause) {
        super(message, cause);
    }
}
