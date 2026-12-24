package com.aiops.assistant.dto;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

/**
 * 创建知识库请求。
 * 归属字段 creatorId 由服务端写入；isPublic 为可选可见性字段，缺省私有，发布归属由服务端校验。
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

    /**
     * 可选：是否发布为公共知识库。缺省（null / false）= 私有，仅创建者可检索；
     * true = 公共库，任何已登录用户可检索。归属由服务端写入，客户端无法指定 creatorId。
     */
    private Boolean isPublic;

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
    public Boolean getIsPublic() { return isPublic; }
    public void setIsPublic(Boolean isPublic) { this.isPublic = isPublic; }
}
