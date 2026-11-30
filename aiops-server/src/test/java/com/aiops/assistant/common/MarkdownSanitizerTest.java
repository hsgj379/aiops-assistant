package com.aiops.assistant.common;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MarkdownSanitizerTest {

    @Test
    void escapesDangerousHtmlOutsideFencedCode() {
        String markdown = "<script>alert('x')</script>\n"
                + "<img src=x onerror=alert(1)> & <b>bold</b>";

        String sanitized = MarkdownSanitizer.sanitize(markdown);

        assertEquals("&lt;script&gt;alert('x')&lt;/script&gt;\n"
                + "&lt;img src=x onerror=alert(1)&gt; & &lt;b&gt;bold&lt;/b&gt;", sanitized);
        assertFalse(sanitized.contains("<script>"));
    }

    @Test
    void preservesHtmlAndLinksInsideBacktickAndTildeFencedCode() {
        String markdown = "正文 <b>加粗</b>\n"
                + "```html\n"
                + "<script>alert(1)</script>\n"
                + "[示例](javascript:alert(1))\n"
                + "```\n"
                + "~~~xml\n"
                + "<img src=x onerror=alert(1)>\n"
                + "~~~";
        String expected = "正文 &lt;b&gt;加粗&lt;/b&gt;\n"
                + "```html\n"
                + "<script>alert(1)</script>\n"
                + "[示例](javascript:alert(1))\n"
                + "```\n"
                + "~~~xml\n"
                + "<img src=x onerror=alert(1)>\n"
                + "~~~";

        assertEquals(expected, MarkdownSanitizer.sanitize(markdown));
    }

    @Test
    void blocksJavascriptLinksCaseInsensitivelyWithoutChangingHttpsLinks() {
        String markdown = "[bad](javascript:alert(1)) "
                + "[upper](  JaVaScRiPt:alert(2)) [ok](https://example.com)";

        String sanitized = MarkdownSanitizer.sanitize(markdown);

        assertEquals("[bad](about:blank#blocked-alert(1)) "
                + "[upper](about:blank#blocked-alert(2)) [ok](https://example.com)", sanitized);
        assertFalse(sanitized.toLowerCase(Locale.ROOT).contains("javascript:"));
    }
}
