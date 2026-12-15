package com.mediq.job;

import java.util.List;
import java.util.UUID;

import com.mediq.job.entity.JobRun;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for {@link JobRun} execution audit rows.
 */
public interface JobRunRepository extends JpaRepository<JobRun, UUID> {

	/** Lists recent runs for a specific job ordered newest-first. */
	List<JobRun> findTop20ByJobNameOrderByStartedAtDesc(JobName jobName);

}
