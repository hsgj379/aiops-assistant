package com.aiops.assistant.dto;

import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Positive;
import javax.validation.constraints.Size;
import java.util.List;

public class KnowledgeSearchRequest {

    @NotBlank(message = "查询文本不能为空")
    @Size(max = 2000, message = "查询文本不能超过 2000 个字符")
    private String query;

    @Size(max = 10, message = "一次最多指定 10 个知识库")
    private List<@Positive Long> knowledgeIds;

    @Min(value = 1, message = "topK 必须大于等于 1")
    @Max(value = 10, message = "topK 不能超过 10")
    private Integer topK;

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }
    public List<Long> getKnowledgeIds() { return knowledgeIds; }
    public void setKnowledgeIds(List<Long> knowledgeIds) { this.knowledgeIds = knowledgeIds; }
    public Integer getTopK() { return topK; }
    public void setTopK(Integer topK) { this.topK = topK; }
}
