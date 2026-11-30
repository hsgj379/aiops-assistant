package com.aiops.assistant.dto;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

/**
 * 创建知识库请求。
 * 不接受 creatorId / userId / isPublic 等服务端或授权字段，避免越权与语义歧义。
 */
public class KnowledgeCreateRequest {

    @NotBlank(message = "标题不能为空")
    @Size(max = 256, message = "标题长度不能超过 256 个字符")
    private String title;

    @Size(max = 1024, message = "描述长度不能超过 1024 个字符")
    private String description;

    @Size(max = 64, message = "分类长度不能超过 64 个字符")
    private String category;

    @NotBlank(message = "正文不能为空")
    @Size(max = 100000, message = "正文长度不能超过 100000 个字符")
    private String content;

    @Size(max = 64, message = "来源长度不能超过 64 个字符")
    private String source;

    @Size(max = 512, message = "来源链接长度不能超过 512 个字符")
    private String sourceUrl;

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }
}
