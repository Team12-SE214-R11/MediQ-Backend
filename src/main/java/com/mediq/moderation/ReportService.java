package com.mediq.moderation;

import java.util.UUID;

import com.mediq.moderation.dto.ReportCreated;
import com.mediq.moderation.entity.Report;

/**
 * Service contract for authenticated members submitting violation reports (API-ADM-01, UC-ADM-001).
 */
public interface ReportService {

	/** Submits a new violation report on behalf of an active member (API-ADM-01). */
	ReportCreated submitReport(UUID reporterId, Report.TargetType targetType, UUID targetId, String reason);

}
