package com.aiops.assistant.dto;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.util.List;

public class AiChatRequest {

    @NotBlank(message = "问题不能为空")
    @Size(max = 2000, message = "问题长度不能超过 2000 个字符")
    private String question;

    /** 默认 false，保证旧客户端仍走普通 Chat；不指定 knowledgeIds 时仅检索本人知识库。 */
    private Boolean useRag = false;

    @Size(max = 5, message = "一次最多指定 5 个知识库")
    private List<Long> knowledgeIds;

    public String getQuestion() { return question; }
    public void setQuestion(String question) { this.question = question; }
    public Boolean getUseRag() { return useRag; }
    public void setUseRag(Boolean useRag) { this.useRag = useRag; }
    public List<Long> getKnowledgeIds() { return knowledgeIds; }
    public void setKnowledgeIds(List<Long> knowledgeIds) { this.knowledgeIds = knowledgeIds; }
}
