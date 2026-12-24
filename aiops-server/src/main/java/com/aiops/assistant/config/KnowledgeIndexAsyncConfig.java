package com.aiops.assistant.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableAsync
@EnableScheduling
public class KnowledgeIndexAsyncConfig {

    @Bean
    public ThreadPoolTaskExecutor knowledgeIndexExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("knowledge-index-");
        // 与诊断/事件线程池一致：队列满时丢弃并记录，不把索引任务退回调用方线程执行
        // （调用方可能是恢复扫描线程，CallerRuns 会让它去跑长耗时的分块+向量化）
        executor.setRejectedExecutionHandler(new AsyncConfig.LoggingDiscardPolicy("knowledge-index"));
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.initialize();
        return executor;
    }
}
