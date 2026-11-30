package com.aiops.assistant.common;

/**
 * 资源不存在或当前用户无权访问。
 * 对外统一使用同一提示，避免通过 ID 探测其他用户的私有资源是否存在。
 */
public class NotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NotFoundException(String message) {
        super(message);
    }
}
