package com.aiops.assistant.common;

/** RAG 基础设施异常，仅携带安全的对外提示。 */
public class RagException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;

    public RagException(int status, String message) {
        super(message);
        this.status = status;
    }

    public RagException(int status, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}
