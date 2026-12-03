package com.mediq.config;

import java.util.concurrent.Executor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** Enables asynchronous execution and configures a bounded executor for outbox email delivery. */
@Configuration(proxyBeanMethods = false)
@EnableAsync
public class AsyncConfig {

	public static final String MAIL_EXECUTOR = "mailTaskExecutor";
	private static final Logger log = LoggerFactory.getLogger(AsyncConfig.class);

	/** Provides a bounded task executor so HTTP requests never wait on SMTP I/O. */
	@Bean(name = MAIL_EXECUTOR)
	Executor mailTaskExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(2);
		executor.setMaxPoolSize(8);
		executor.setQueueCapacity(200);
		executor.setThreadNamePrefix("mediq-mail-");
		executor.setWaitForTasksToCompleteOnShutdown(true);
		executor.setAwaitTerminationSeconds(10);
		// Defer saturated bursts to the scheduled outbox poll instead of failing or blocking HTTP callers.
		executor.setRejectedExecutionHandler(
				(task, pool) -> log.warn("Mail async queue saturated; deferring dispatch to outbox scheduler"));
		executor.initialize();
		return executor;
	}

}
