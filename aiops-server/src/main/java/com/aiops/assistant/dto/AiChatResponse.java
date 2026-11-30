package com.aiops.assistant.dto;

import java.util.ArrayList;
import java.util.List;

public class AiChatResponse {

    private String answer;

    private String model;

    /** 本次模型调用耗时（毫秒） */
    private long elapsedMs;

    private boolean ragUsed;
    private boolean ragDegraded;
    private String ragMessage;
    private List<KnowledgeSource> sources = new ArrayList<KnowledgeSource>();

    public boolean isRagUsed() { return ragUsed; }
    public void setRagUsed(boolean ragUsed) { this.ragUsed = ragUsed; }
    public boolean isRagDegraded() { return ragDegraded; }
    public void setRagDegraded(boolean ragDegraded) { this.ragDegraded = ragDegraded; }
    public String getRagMessage() { return ragMessage; }
    public void setRagMessage(String ragMessage) { this.ragMessage = ragMessage; }
    public List<KnowledgeSource> getSources() { return sources; }
    public void setSources(List<KnowledgeSource> sources) { this.sources = sources; }

    public String getAnswer() { return answer; }
    public void setAnswer(String answer) { this.answer = answer; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public long getElapsedMs() { return elapsedMs; }
    public void setElapsedMs(long elapsedMs) { this.elapsedMs = elapsedMs; }
}
