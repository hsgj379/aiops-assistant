package com.aiops.assistant.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 异步线程池配置。Diagnosis 和 Incident 用独立线程池隔离，
 * 避免诊断 AI 调用长耗时阻塞 Incident 聚合。
 *
 * <p>两个关键约束（升级前缺失，导致恢复调度可能饥饿）：
 * <ol>
 *   <li>显式声明 {@link TaskScheduler}，池大小 2。Spring Boot 默认调度器只有 1 个线程，
 *       诊断恢复扫描与索引恢复扫描（以及新增的 Incident 对账）会互相排队；</li>
 *   <li>拒绝策略改为"丢弃 + 告警日志"，不再用 {@code CallerRunsPolicy}。
 *       CallerRuns 会让**发起调用的线程**（可能是调度线程或 webhook 请求线程）直接执行
 *       最长数分钟的 AI 调用，等于把调度线程拖死；而任务本身有 DB 状态兜底
 *       （诊断/索引恢复扫描会重新唤醒 PENDING 任务，Incident 有对账任务），
 *       丢弃一次唤醒不会造成业务丢失。</li>
 * </ol>
 */
@Configuration
@EnableAsync
public class AsyncConfig {

    private static final Logger log = LoggerFactory.getLogger(AsyncConfig.class);

    @Bean(name = "diagnosisExecutor")
    public Executor diagnosisExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("diagnosis-");
        executor.setRejectedExecutionHandler(new LoggingDiscardPolicy("diagnosis"));
        executor.initialize();
        return executor;
    }

    @Bean(name = "incidentExecutor")
    public Executor incidentExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("incident-");
        executor.setRejectedExecutionHandler(new LoggingDiscardPolicy("incident"));
        executor.initialize();
        return executor;
    }

    /**
     * 恢复 / 对账任务专用调度器：独立池（2 线程），一个扫描变慢不会阻塞另一个。
     */
    @Bean
    public TaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("sched-");
        scheduler.setDaemon(true);
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        scheduler.initialize();
        return scheduler;
    }

    /**
     * 队列满时丢弃并记录指标日志，绝不把任务回退到调用方线程执行。
     *
     * <p>为什么不抛异常：{@code @Async} 提交被拒绝会把 {@code TaskRejectedException}
     * 抛进业务线程（例如 webhook 事务里发布事件），把一次"唤醒失败"升级成 500。
     */
    static final class LoggingDiscardPolicy implements RejectedExecutionHandler {

        private final String poolName;
        private final AtomicLong rejected = new AtomicLong();

        LoggingDiscardPolicy(String poolName) {
            this.poolName = poolName;
        }

        @Override
        public void rejectedExecution(Runnable r, ThreadPoolExecutor executor) {
            long count = rejected.incrementAndGet();
            log.warn("线程池已满，丢弃本次唤醒: pool={}, rejectedTotal={}, active={}, queue={}",
                    poolName, count, executor.getActiveCount(), executor.getQueue().size());
        }
    }
}
