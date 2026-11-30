package com.aiops.assistant.service.impl;

import com.aiops.assistant.config.RagChunkProperties;
import com.aiops.assistant.dto.ChunkData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class MarkdownChunkingServiceImplTest {

    private MarkdownChunkingServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new MarkdownChunkingServiceImpl(new RagChunkProperties());
    }

    @Test
    void shouldUseDefaultConfiguration() {
        RagChunkProperties properties = new RagChunkProperties();

        assertEquals(800, properties.getTargetSize());
        assertEquals(1200, properties.getMaxSize());
        assertEquals(100, properties.getOverlap());
    }

    @Test
    void shouldKeepMultiLevelHeadingPathsAndMarkdownStructures() {
        String markdown = "# 平台\n\n"
                + "平台介绍。\n\n"
                + "## 安装\n\n"
                + "先安装 `agent`，再启动服务。\n\n"
                + "### Linux\n\n"
                + "- 更新索引\n"
                + "- 安装代理\n\n"
                + "> 注意执行权限\n\n"
                + "| 系统 | 状态 |\n"
                + "| --- | --- |\n"
                + "| Linux | OK |";

        List<ChunkData> chunks = service.chunk(markdown);

        assertEquals("平台", findByContent(chunks, "平台介绍").getHeading());
        assertEquals("平台 > 安装", findByContent(chunks, "先安装").getHeading());
        ChunkData linux = findByContent(chunks, "- 更新索引");
        assertEquals("平台 > 安装 > Linux", linux.getHeading());
        assertTrue(linux.getContent().contains("> 注意执行权限"));
        assertTrue(linux.getContent().contains("| Linux | OK |"));
    }

    @Test
    void shouldPreferParagraphBoundariesWhenPacking() {
        RagChunkProperties properties = new RagChunkProperties();
        properties.setTargetSize(80);
        properties.setMaxSize(140);
        properties.setOverlap(10);
        service = new MarkdownChunkingServiceImpl(properties);
        String first = repeat("第一段中文abc。", 5);
        String second = repeat("Second paragraph ", 4);

        List<ChunkData> chunks = service.chunk("# 段落\n\n" + first + "\n\n" + second);

        assertTrue(chunks.size() >= 2);
        assertTrue(chunks.get(0).getContent().contains(first));
        assertTrue(findByContent(chunks, second).getContent().contains(second));
        for (ChunkData chunk : chunks) {
            assertEquals("段落", chunk.getHeading());
            assertTrue(chunk.getContent().length() <= 140);
        }
    }

    @Test
    void shouldSplitLongParagraphSafelyWithinMaximumSize() {
        String text = repeat("中文abc😀", 400);

        List<ChunkData> chunks = service.chunk("# 长段落\n\n" + text);

        assertTrue(chunks.size() >= 3);
        for (ChunkData chunk : chunks) {
            assertEquals("长段落", chunk.getHeading());
            assertFalse(chunk.getContent().trim().isEmpty());
            assertTrue(chunk.getContent().length() <= 1200);
            assertNoUnpairedSurrogates(chunk.getContent());
        }
    }

    @Test
    void shouldKeepFencedCodeBlockCompleteWhenItFitsMaximumSize() {
        String code = "```text\n" + repeat("# 不是标题 中文 code\n", 60) + "```";
        assertTrue(code.length() > 800);
        assertTrue(code.length() <= 1200);

        List<ChunkData> chunks = service.chunk(
                "# 代码\n\n前置说明。\n\n" + code + "\n\n后置说明。");

        ChunkData codeChunk = findByContent(chunks, code);
        assertEquals("代码", codeChunk.getHeading());
        assertTrue(codeChunk.getContent().contains(code));
        assertEquals("代码", findByContent(chunks, "后置说明").getHeading());
        for (ChunkData chunk : chunks) {
            assertFalse(chunk.getHeading().contains("不是标题"));
        }
    }

    @Test
    void shouldReturnNoEmptyChunksForEmptyDocumentOrBlankBlocks() {
        assertTrue(service.chunk(null).isEmpty());
        assertTrue(service.chunk("").isEmpty());
        assertTrue(service.chunk(" \n\t\n\n").isEmpty());
        assertTrue(service.chunk("# 只有标题\n\n \n\n").isEmpty());

        List<ChunkData> chunks = service.chunk("\n\n# 标题\n\n\n正文\n\n \n\n");
        assertEquals(1, chunks.size());
        assertEquals("正文", chunks.get(0).getContent());
        for (ChunkData chunk : chunks) {
            assertFalse(chunk.getContent().trim().isEmpty());
        }
    }

    @Test
    void shouldApplyConfiguredOverlapBetweenAdjacentChunks() {
        String text = repeat("abcdefghijklmnopqrstuvwxyz中文0123456789", 100);

        List<ChunkData> chunks = service.chunk("# 重叠\n\n" + text);

        assertTrue(chunks.size() >= 3);
        for (int i = 1; i < chunks.size(); i++) {
            String previous = chunks.get(i - 1).getContent();
            String current = chunks.get(i).getContent();
            String expectedOverlap = previous.substring(previous.length() - 100);
            assertTrue(current.startsWith(expectedOverlap));
            assertTrue(current.length() <= 1200);
        }
    }

    @Test
    void shouldKeepChineseEnglishContentInStableOrder() {
        String markdown = "# 混合\n\n"
                + "中文段落 with English and `inlineCode()`。\n\n"
                + "1. 第一项\n"
                + "2. Second item\n\n"
                + "> 引用 quote\n\n"
                + "| 名称 | Value |\n"
                + "| --- | --- |\n"
                + "| 中文 | English |";

        List<ChunkData> first = service.chunk(markdown);
        List<ChunkData> second = service.chunk(markdown);

        assertEquals(1, first.size());
        String content = first.get(0).getContent();
        int chinese = content.indexOf("中文段落");
        int list = content.indexOf("1. 第一项");
        int quote = content.indexOf("> 引用 quote");
        int table = content.indexOf("| 中文 | English |");
        assertTrue(chinese >= 0);
        assertTrue(list > chinese);
        assertTrue(quote > list);
        assertTrue(table > quote);

        assertEquals(first.size(), second.size());
        for (int i = 0; i < first.size(); i++) {
            assertEquals(first.get(i).getHeading(), second.get(i).getHeading());
            assertEquals(first.get(i).getContent(), second.get(i).getContent());
        }
    }

    private static ChunkData findByContent(List<ChunkData> chunks, String text) {
        for (ChunkData chunk : chunks) {
            if (chunk.getContent().contains(text)) {
                return chunk;
            }
        }
        fail("未找到包含指定内容的分块: " + text);
        return null;
    }

    private static String repeat(String text, int count) {
        StringBuilder result = new StringBuilder(text.length() * count);
        for (int i = 0; i < count; i++) {
            result.append(text);
        }
        return result.toString();
    }

    private static void assertNoUnpairedSurrogates(String text) {
        for (int i = 0; i < text.length(); i++) {
            char current = text.charAt(i);
            if (Character.isHighSurrogate(current)) {
                assertTrue(i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1)));
                i++;
            } else {
                assertFalse(Character.isLowSurrogate(current));
            }
        }
    }
}
