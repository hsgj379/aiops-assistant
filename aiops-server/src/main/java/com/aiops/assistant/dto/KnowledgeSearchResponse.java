package com.aiops.assistant.dto;

import java.util.ArrayList;
import java.util.List;

public class KnowledgeSearchResponse {

    private int total;
    private List<KnowledgeSource> sources = new ArrayList<KnowledgeSource>();

    public int getTotal() { return total; }
    public void setTotal(int total) { this.total = total; }
    public List<KnowledgeSource> getSources() { return sources; }
    public void setSources(List<KnowledgeSource> sources) { this.sources = sources; }
}
