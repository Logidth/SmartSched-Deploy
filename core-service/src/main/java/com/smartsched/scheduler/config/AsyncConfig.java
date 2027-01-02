package com.smartsched.scheduler.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.task.DelegatingSecurityContextAsyncTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
@EnableAsync
public class AsyncConfig {

    /**
     * Bounded executor for asynchronous timetable generation.
     * The server has only 512 MB RAM, so concurrency is capped at 2
     * threads with a small queue of 10 pending jobs.
     * Wrapped in DelegatingSecurityContextAsyncTaskExecutor so the
     * caller's SecurityContext is propagated to the async thread
     * (required by CurrentUserService / validateDepartmentAccess).
     */
    @Bean(name = "schedulerTaskExecutor")
    public Executor schedulerTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("sched-");
        executor.initialize();
        return new DelegatingSecurityContextAsyncTaskExecutor(executor);
    }
}
