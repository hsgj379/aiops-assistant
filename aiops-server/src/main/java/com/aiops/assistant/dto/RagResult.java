package com.aiops.assistant.dto;

import java.util.ArrayList;
import java.util.List;

/** 内部检索结果：context 中实际出现的片段与 sources 严格一一对应。 */
public class RagResult {

    private String context = "";
    private List<KnowledgeSource> sources = new ArrayList<KnowledgeSource>();

    public String getContext() { return context; }
    public void setContext(String context) { this.context = context; }
    public List<KnowledgeSource> getSources() { return sources; }
    public void setSources(List<KnowledgeSource> sources) { this.sources = sources; }
    public boolean isUsed() { return context != null && !context.isEmpty() && !sources.isEmpty(); }
}
