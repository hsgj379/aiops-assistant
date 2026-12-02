package com.aiops.assistant.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.DelegatingServletInputStream;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.servlet.FilterChain;
import javax.servlet.ServletInputStream;
import javax.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Webhook 请求体大小限制单测：Content-Length 预检 + 实际读取硬上限。
 */
class WebhookBodySizeLimitFilterTest {

    private static final long LIMIT = 16L;

    private WebhookProperties properties;
    private WebhookBodySizeLimitFilter filter;

    @BeforeEach
    void setUp() {
        properties = new WebhookProperties();
        properties.setMaxBodyBytes(LIMIT);
        filter = new WebhookBodySizeLimitFilter(properties);
    }

    @Test
    void declaredContentLengthExceedsLimit_returns413WithoutReadingBody() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn("/api/webhook/alertmanager");
        when(request.getContentLengthLong()).thenReturn(64L);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainInvoked = new AtomicBoolean(false);
        FilterChain chain = (req, res) -> chainInvoked.set(true);

        filter.doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
        assertTrue(response.getContentAsString().contains("payload_too_large"));
        assertFalse(chainInvoked.get());
        verify(request, never()).getInputStream();
    }

    @Test
    void forgedSmallerContentLength_stillLimitedByActualBytes() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn("/api/webhook/alertmanager");
        // 谎报只读 4 字节，实际有 64 字节
        when(request.getContentLengthLong()).thenReturn(4L);
        when(request.getInputStream()).thenReturn(stream(new byte[64]));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = drainChain();

        filter.doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
    }

    @Test
    void missingContentLength_chunkedBodyStillLimited() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn("/api/webhook/alertmanager");
        when(request.getContentLengthLong()).thenReturn(-1L);
        when(request.getInputStream()).thenReturn(stream(new byte[64]));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = drainChain();

        filter.doFilter(request, response, chain);

        assertEquals(413, response.getStatus());
    }

    @Test
    void bodyWithinLimit_passesThrough() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn("/api/webhook/alertmanager");
        when(request.getContentLengthLong()).thenReturn(8L);
        when(request.getInputStream()).thenReturn(stream(new byte[8]));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainInvoked = new AtomicBoolean(false);
        FilterChain chain = (req, res) -> {
            drain(req.getInputStream());
            chainInvoked.set(true);
        };

        filter.doFilter(request, response, chain);

        assertTrue(chainInvoked.get());
        assertEquals(200, response.getStatus());
    }

    @Test
    void nonWebhookPath_isNotFiltered() throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getRequestURI()).thenReturn("/api/alerts");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainInvoked = new AtomicBoolean(false);
        FilterChain chain = (req, res) -> chainInvoked.set(true);

        filter.doFilter(request, response, chain);

        assertTrue(chainInvoked.get());
        assertEquals(200, response.getStatus());
    }

    private static ServletInputStream stream(byte[] bytes) {
        return new DelegatingServletInputStream(new ByteArrayInputStream(bytes));
    }

    private static FilterChain drainChain() {
        return (req, res) -> {
            try {
                drain(req.getInputStream());
            } catch (java.io.IOException ex) {
                throw new RuntimeException(ex);
            }
        };
    }

    private static void drain(ServletInputStream in) throws java.io.IOException {
        byte[] buf = new byte[8];
        while (in.read(buf) != -1) {
            // consume
        }
    }
}
