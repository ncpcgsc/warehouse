package com.sunlee.sys.exception;

/**
 * 权限不足异常（v1.8.64 / ERR-02）。
 *
 * <p>继承 {@link BusinessException} 以保持事务回滚语义与既有 catch(BusinessException) 调用点不变，
 * 但由 {@code GlobalExceptionHandler} 特化为 HTTP 403，使「权限不足」与「业务校验失败（200+code=-1）」
 * 在协议层可区分——前端与网关无需解析中文 msg 文本即可识别越权访问。
 *
 * <p>仅用于 RBAC 拦截器判定无权的场景；业务层面的"单据已审核不能修改"等仍用 BusinessException。
 */
public class ForbiddenException extends BusinessException {

    public ForbiddenException(String message) {
        super(message);
    }

    public ForbiddenException(String message, Throwable cause) {
        super(message, cause);
    }
}
