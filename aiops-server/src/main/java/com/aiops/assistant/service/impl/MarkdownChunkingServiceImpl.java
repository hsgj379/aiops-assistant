package com.aiops.assistant.service.impl;

import com.aiops.assistant.config.RagChunkProperties;
import com.aiops.assistant.dto.ChunkData;
import com.aiops.assistant.service.MarkdownChunkingService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 基于行边界的轻量 Markdown 分块器，不尝试构建完整 Markdown AST。
 */
@Service
public class MarkdownChunkingServiceImpl implements MarkdownChunkingService {

    private static final String BLOCK_SEPARATOR = "\n\n";

    private final RagChunkProperties properties;

    public MarkdownChunkingServiceImpl(RagChunkProperties properties) {
        this.properties = properties;
    }

    @Override
    public List<ChunkData> chunk(String markdown) {
        if (markdown == null || markdown.trim().isEmpty()) {
            return Collections.emptyList();
        }

        String normalized = markdown.replace("\r\n", "\n").replace('\r', '\n');
        List<MutableChunk> chunks = packBlocks(parseBlocks(normalized));
        return addOverlap(chunks);
    }

    private List<Block> parseBlocks(String markdown) {
        List<Block> blocks = new ArrayList<Block>();
        String[] lines = markdown.split("\n", -1);
        String[] headings = new String[6];
        StringBuilder paragraph = new StringBuilder();
        int section = 0;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Fence fence = openingFence(line);
            if (fence != null) {
                flushParagraph(blocks, paragraph, headings, section);
                StringBuilder code = new StringBuilder(line);
                while (i + 1 < lines.length) {
                    line = lines[++i];
                    code.append('\n').append(line);
                    if (isClosingFence(line, fence)) {
                        break;
                    }
                }
                addBlock(blocks, code.toString(), headings, section);
                continue;
            }

            Heading heading = parseHeading(line);
            if (heading != null) {
                flushParagraph(blocks, paragraph, headings, section);
                headings[heading.level - 1] = heading.title;
                for (int level = heading.level; level < headings.length; level++) {
                    headings[level] = null;
                }
                section++;
                continue;
            }

            if (line.trim().isEmpty()) {
                flushParagraph(blocks, paragraph, headings, section);
            } else {
                if (paragraph.length() > 0) {
                    paragraph.append('\n');
                }
                paragraph.append(line);
            }
        }
        flushParagraph(blocks, paragraph, headings, section);
        return blocks;
    }

    private void flushParagraph(List<Block> blocks, StringBuilder paragraph,
                                String[] headings, int section) {
        if (paragraph.length() > 0) {
            addBlock(blocks, paragraph.toString(), headings, section);
            paragraph.setLength(0);
        }
    }

    private void addBlock(List<Block> blocks, String text, String[] headings, int section) {
        if (text != null && !text.trim().isEmpty()) {
            blocks.add(new Block(headingPath(headings), text, section));
        }
    }

    private String headingPath(String[] headings) {
        StringBuilder path = new StringBuilder();
        for (String heading : headings) {
            if (heading == null || heading.isEmpty()) {
                continue;
            }
            if (path.length() > 0) {
                path.append(" > ");
            }
            path.append(heading);
        }
        return path.toString();
    }

    private List<MutableChunk> packBlocks(List<Block> blocks) {
        List<MutableChunk> chunks = new ArrayList<MutableChunk>();
        MutableChunk current = null;

        for (Block block : blocks) {
            if (current != null && current.section != block.section) {
                chunks.add(current);
                current = null;
            }

            if (block.text.length() > properties.getMaxSize()) {
                if (current != null) {
                    chunks.add(current);
                    current = null;
                }
                splitOversizedBlock(block, chunks);
                continue;
            }

            if (current == null) {
                current = new MutableChunk(block.heading, block.text, block.section);
            } else if (current.content.length() + BLOCK_SEPARATOR.length()
                    + block.text.length() <= properties.getTargetSize()) {
                current.append(block.text);
            } else {
                chunks.add(current);
                current = new MutableChunk(block.heading, block.text, block.section);
            }
        }

        if (current != null) {
            chunks.add(current);
        }
        return chunks;
    }

    private void splitOversizedBlock(Block block, List<MutableChunk> chunks) {
        int overlapAllowance = Math.max(1,
                properties.getMaxSize() - properties.getOverlap() - 1);
        int partSize = Math.max(1, Math.min(properties.getTargetSize(), overlapAllowance));
        String text = block.text;
        int start = 0;

        while (start < text.length()) {
            int end = Math.min(text.length(), start + partSize);
            if (end < text.length() && end > start
                    && Character.isHighSurrogate(text.charAt(end - 1))
                    && Character.isLowSurrogate(text.charAt(end))) {
                end--;
            }
            if (end == start) {
                end = Math.min(text.length(), start + 2);
            }
            String part = text.substring(start, end);
            if (!part.trim().isEmpty()) {
                chunks.add(new MutableChunk(block.heading, part, block.section));
            }
            start = end;
        }
    }

    private List<ChunkData> addOverlap(List<MutableChunk> chunks) {
        if (chunks.isEmpty()) {
            return Collections.emptyList();
        }

        List<ChunkData> result = new ArrayList<ChunkData>(chunks.size());
        String previousContent = null;
        int previousSection = -1;

        for (MutableChunk chunk : chunks) {
            String content = chunk.content.toString();
            if (previousContent != null && previousSection == chunk.section) {
                int available = properties.getMaxSize() - content.length() - 1;
                int overlapLength = Math.min(properties.getOverlap(),
                        Math.min(previousContent.length(), Math.max(0, available)));
                if (overlapLength > 0) {
                    int start = previousContent.length() - overlapLength;
                    if (start > 0 && Character.isLowSurrogate(previousContent.charAt(start))
                            && Character.isHighSurrogate(previousContent.charAt(start - 1))) {
                        start++;
                    }
                    content = previousContent.substring(start) + "\n" + content;
                }
            }
            if (!content.trim().isEmpty()) {
                result.add(new ChunkData(chunk.heading, content));
            }
            previousContent = content;
            previousSection = chunk.section;
        }
        return result;
    }

    private Heading parseHeading(String line) {
        int position = indentationEnd(line);
        if (position < 0 || position >= line.length() || line.charAt(position) != '#') {
            return null;
        }

        int start = position;
        while (position < line.length() && line.charAt(position) == '#') {
            position++;
        }
        int level = position - start;
        if (level > 6) {
            return null;
        }
        if (position < line.length()) {
            char next = line.charAt(position);
            if (next != ' ' && next != '\t') {
                return null;
            }
        }

        String title = line.substring(position).trim();
        title = title.replaceFirst("[ \\t]+#+[ \\t]*$", "").trim();
        return new Heading(level, title);
    }

    private Fence openingFence(String line) {
        int position = indentationEnd(line);
        if (position < 0 || position >= line.length()) {
            return null;
        }
        char marker = line.charAt(position);
        if (marker != '`' && marker != '~') {
            return null;
        }

        int start = position;
        while (position < line.length() && line.charAt(position) == marker) {
            position++;
        }
        int count = position - start;
        if (count < 3) {
            return null;
        }
        if (marker == '`' && line.substring(position).indexOf('`') >= 0) {
            return null;
        }
        return new Fence(marker, count);
    }

    private boolean isClosingFence(String line, Fence fence) {
        int position = indentationEnd(line);
        if (position < 0 || position >= line.length()
                || line.charAt(position) != fence.marker) {
            return false;
        }
        int start = position;
        while (position < line.length() && line.charAt(position) == fence.marker) {
            position++;
        }
        return position - start >= fence.length && line.substring(position).trim().isEmpty();
    }

    private int indentationEnd(String line) {
        int position = 0;
        while (position < line.length() && position < 4 && line.charAt(position) == ' ') {
            position++;
        }
        return position <= 3 ? position : -1;
    }

    private static final class Heading {
        private final int level;
        private final String title;

        private Heading(int level, String title) {
            this.level = level;
            this.title = title;
        }
    }

    private static final class Fence {
        private final char marker;
        private final int length;

        private Fence(char marker, int length) {
            this.marker = marker;
            this.length = length;
        }
    }

    private static final class Block {
        private final String heading;
        private final String text;
        private final int section;

        private Block(String heading, String text, int section) {
            this.heading = heading;
            this.text = text;
            this.section = section;
        }
    }

    private static final class MutableChunk {
        private final String heading;
        private final StringBuilder content;
        private final int section;

        private MutableChunk(String heading, String content, int section) {
            this.heading = heading;
            this.content = new StringBuilder(content);
            this.section = section;
        }

        private void append(String text) {
            content.append(BLOCK_SEPARATOR).append(text);
        }
    }
}
