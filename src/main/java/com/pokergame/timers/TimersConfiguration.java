package com.pokergame.timers;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler;

/** Spring configuration for scheduling: the virtual-thread scheduler and {@code @Scheduled} support. */
@Configuration
@EnableScheduling
class TimersConfiguration {

    private static final long SHUTDOWN_TIMEOUT_MS = 15_000L;

    /** The scheduler timers run on; shutting down waits up to 15 seconds for running tasks. */
    @Bean
    SimpleAsyncTaskScheduler taskScheduler() {
        SimpleAsyncTaskScheduler scheduler = new SimpleAsyncTaskScheduler();
        scheduler.setVirtualThreads(true);
        scheduler.setThreadNamePrefix("TaskScheduler-");
        scheduler.setTaskTerminationTimeout(SHUTDOWN_TIMEOUT_MS);
        return scheduler;
    }
}
