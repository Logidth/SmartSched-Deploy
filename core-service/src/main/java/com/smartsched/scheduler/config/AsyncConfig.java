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
     * Capped at 1 thread (queue of 10) to avoid cross-class faculty/room
     * collisions and keep peak heap usage low on the 256 MB heap instance.
     * Wrapped in DelegatingSecurityContextAsyncTaskExecutor so the
     * caller's SecurityContext is propagated to the async thread
     * (required by CurrentUserService / validateDepartmentAccess).
     */
    @Bean(name = "schedulerTaskExecutor")
    public Executor schedulerTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(10);
        executor.setThreadNamePrefix("sched-");
        executor.initialize();
        return new DelegatingSecurityContextAsyncTaskExecutor(executor);
    }
}
