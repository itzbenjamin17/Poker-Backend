package com.pokergame.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler;

/** Configures the virtual-thread scheduler used for game deadlines and delayed lifecycle work. */
@Configuration
@EnableScheduling
public class AsyncConfiguration {

    private static final long TASK_TERMINATION_TIMEOUT_MS = 15_000L;

    /**
     * Creates the virtual-thread scheduler used for game deadlines and delayed lifecycle work.
     *
     * @return configured virtual-thread game-task scheduler
     */
    @Bean(name = "taskScheduler")
    public SimpleAsyncTaskScheduler taskScheduler() {
        SimpleAsyncTaskScheduler scheduler = new SimpleAsyncTaskScheduler();
        scheduler.setVirtualThreads(true);
        scheduler.setThreadNamePrefix("TaskScheduler-");
        scheduler.setTaskDecorator(new MdcTaskDecorator());
        scheduler.setTaskTerminationTimeout(TASK_TERMINATION_TIMEOUT_MS);
        return scheduler;
    }
}
