package com.aiops.assistant.dto;

import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;

public class KnowledgeContentUpdateRequest {

    @NotNull(message = "正文不能为 null；清空正文请传空字符串")
    @Size(max = 100000, message = "正文长度不能超过 100000 个字符")
    private String content;

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
}
