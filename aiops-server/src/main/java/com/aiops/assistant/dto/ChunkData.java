package com.aiops.assistant.dto;

/**
 * 一个 Markdown 分块，heading 为完整的标题路径。
 */
public class ChunkData {

    private final String heading;
    private final String content;

    public ChunkData(String heading, String content) {
        this.heading = heading == null ? "" : heading;
        this.content = content;
    }

    public String getHeading() {
        return heading;
    }

    public String getContent() {
        return content;
    }
}
