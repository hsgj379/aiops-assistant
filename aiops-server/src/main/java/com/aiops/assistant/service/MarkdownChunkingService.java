package com.aiops.assistant.service;

import com.aiops.assistant.dto.ChunkData;

import java.util.List;

public interface MarkdownChunkingService {

    List<ChunkData> chunk(String markdown);
}
