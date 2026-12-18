package com.aiops.assistant.common;

/**
 * AI 模块统一异常：携带对外的 HTTP 状态码、机器可判的错误码与安全提示文案。
 * 不保存上游原始响应、请求头或密钥，避免泄露。
 *
 * <p>{@link #getStatus()} 是对外语义（也用于默认重试判定：429 / 5xx 可重试），
 * {@link #getCode()} 用于区分<b>同为 5xx 但不该重试</b>的情况
 * （密钥错误、未配置、上游返回格式不可解析）。调用方<b>不应</b>匹配
 * {@link #getMessage()} 文案来判断行为——文案会改，错误码不会。
 */
public class AiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** 鉴权失败（上游 401/403 被包装成 502）：重试无意义 */
    public static final String CODE_AUTH_FAILED = "AI_AUTH_FAILED";

    /** 密钥未配置：重试无意义，需人工改配置 */
    public static final String CODE_NOT_CONFIGURED = "AI_NOT_CONFIGURED";

    /** 上游返回内容无法解析 / 字段非法：重试大概率重复失败（常见于输出被截断） */
    public static final String CODE_INVALID_RESPONSE = "AI_INVALID_RESPONSE";

    private final int status;

    /** 机器可判错误码，可为 {@code null}（表示按 status 走默认规则） */
    private final String code;

    public AiException(int status, String message) {
        this(status, message, null);
    }

    public AiException(int status, String message, String code) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
