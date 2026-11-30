package com.aiops.assistant.common;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 后端不渲染 Markdown；同时将围栏代码外的原始 HTML 转为文本，避免下游直接渲染时执行。 */
public final class MarkdownSanitizer {

    private static final Pattern HTML_TAG = Pattern.compile("<\\s*/?\\s*[A-Za-z][^>]*>");
    private static final Pattern JAVASCRIPT_LINK = Pattern.compile("(?i)\\]\\(\\s*javascript:");

    private MarkdownSanitizer() {
    }

    public static String sanitize(String markdown) {
        if (markdown == null) {
            return "";
        }
        String[] lines = markdown.split("\\r?\\n", -1);
        StringBuilder result = new StringBuilder(markdown.length());
        boolean fenced = false;
        String fence = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                String marker = trimmed.substring(0, 3);
                if (!fenced) {
                    fenced = true;
                    fence = marker;
                } else if (marker.equals(fence)) {
                    fenced = false;
                    fence = null;
                }
            } else if (!fenced) {
                line = escapeHtml(line);
            }
            result.append(line);
            if (i + 1 < lines.length) {
                result.append('\n');
            }
        }
        return result.toString();
    }

    private static String escapeHtml(String line) {
        Matcher matcher = HTML_TAG.matcher(line);
        StringBuffer buffer = new StringBuffer();
        while (matcher.find()) {
            String escaped = matcher.group().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            matcher.appendReplacement(buffer, Matcher.quoteReplacement(escaped));
        }
        matcher.appendTail(buffer);
        return JAVASCRIPT_LINK.matcher(buffer.toString()).replaceAll("](about:blank#blocked-");
    }
}
