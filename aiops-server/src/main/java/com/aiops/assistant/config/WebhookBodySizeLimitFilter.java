package com.aiops.assistant.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.servlet.FilterChain;
import javax.servlet.ReadListener;
import javax.servlet.ServletException;
import javax.servlet.ServletInputStream;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * Webhook 请求体大小限制过滤器。
 *
 * <p>不依赖 `max-swallow-size`（那只影响错误响应时的丢弃行为），而是：
 * <ol>
 *   <li>优先检查 {@code Content-Length}，超限立即 413，不读取请求体；</li>
 *   <li>否则用受限输入流包装请求：读取超过上限时抛出 {@link PayloadTooLargeException}，
 *       即使 Content-Length 缺失或被伪造（chunked / 谎报更小），实际读取量仍受硬上限约束；</li>
 *   <li>捕获异常后返回 413。</li>
 * </ol>
 * 仅作用于 {@code /api/webhook/} 路径，不影响其他接口。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class WebhookBodySizeLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(WebhookBodySizeLimitFilter.class);

    static final String WEBHOOK_PATH_PREFIX = "/api/webhook/";

    private final WebhookProperties properties;

    public WebhookBodySizeLimitFilter(WebhookProperties properties) {
        this.properties = properties;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri == null || !uri.startsWith(WEBHOOK_PATH_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long limit = properties.getMaxBodyBytes();

        long declared = request.getContentLengthLong();
        if (declared > limit) {
            log.warn("Webhook 请求体超限（Content-Length）: declared={}, limit={}", declared, limit);
            writeTooLarge(response, limit);
            return;
        }

        try {
            filterChain.doFilter(new LimitedRequest(request, limit), response);
        } catch (Exception ex) {
            if (isPayloadTooLarge(ex)) {
                log.warn("Webhook 请求体超限（实际读取）: limit={}", limit);
                if (!response.isCommitted()) {
                    response.resetBuffer();
                    writeTooLarge(response, limit);
                }
                return;
            }
            if (ex instanceof ServletException) {
                throw (ServletException) ex;
            }
            if (ex instanceof IOException) {
                throw (IOException) ex;
            }
            if (ex instanceof RuntimeException) {
                throw (RuntimeException) ex;
            }
            throw new ServletException(ex);
        }
    }

    private static boolean isPayloadTooLarge(Throwable ex) {
        Throwable current = ex;
        int depth = 0;
        while (current != null && depth < 10) {
            if (current instanceof PayloadTooLargeException) {
                return true;
            }
            current = current.getCause();
            depth++;
        }
        return false;
    }

    private static void writeTooLarge(HttpServletResponse response, long limit) throws IOException {
        response.setStatus(413);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"status\":\"error\",\"error\":\"payload_too_large\",\"maxBytes\":" + limit + "}");
    }

    /** 读取超限异常 —— 由受限输入流抛出，经 Spring 消息转换器向上传播。 */
    public static class PayloadTooLargeException extends RuntimeException {
        public PayloadTooLargeException(long limit) {
            super("request body exceeds limit of " + limit + " bytes");
        }
    }

    /** 包装请求，使 getInputStream() 返回受限流。 */
    private static final class LimitedRequest extends HttpServletRequestWrapper {
        private final long limit;

        LimitedRequest(HttpServletRequest request, long limit) {
            super(request);
            this.limit = limit;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            return new LimitedServletInputStream(super.getInputStream(), limit);
        }
    }

    /** 受限 ServletInputStream：累计读取超过 limit 时抛出异常。 */
    private static final class LimitedServletInputStream extends ServletInputStream {
        private final ServletInputStream delegate;
        private final long limit;
        private long count;

        LimitedServletInputStream(ServletInputStream delegate, long limit) {
            this.delegate = delegate;
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int b = delegate.read();
            if (b >= 0) {
                count++;
                if (count > limit) {
                    throw new PayloadTooLargeException(limit);
                }
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            long remaining = limit - count;
            if (remaining < 0) {
                throw new PayloadTooLargeException(limit);
            }
            int toRead = (int) Math.min((long) len, remaining + 1);
            int n = delegate.read(b, off, toRead);
            if (n > 0) {
                count += n;
                if (count > limit) {
                    throw new PayloadTooLargeException(limit);
                }
            }
            return n;
        }

        @Override
        public boolean isFinished() {
            return delegate.isFinished();
        }

        @Override
        public boolean isReady() {
            return delegate.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            delegate.setReadListener(listener);
        }
    }
}
