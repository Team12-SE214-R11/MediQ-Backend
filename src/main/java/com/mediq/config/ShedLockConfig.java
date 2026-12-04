package com.mediq.config;

import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Configures ShedLock distributed locking backed by PostgreSQL for scheduled jobs.
 */
@Configuration(proxyBeanMethods = false)
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
@ConditionalOnProperty(name = "mediq.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class ShedLockConfig {

	/**
	 * Creates a JDBC-backed {@link LockProvider} synchronized via database UTC time.
	 *
	 * @param dataSource primary JDBC data source containing the {@code shedlock} table
	 * @return distributed lock provider using {@code JdbcTemplate}
	 */
	@Bean
	public LockProvider lockProvider(DataSource dataSource) {
		return new JdbcTemplateLockProvider(
			JdbcTemplateLockProvider.Configuration.builder()
				.withJdbcTemplate(new JdbcTemplate(dataSource))
				.usingDbTime()
				.build()
		);
	}

}
