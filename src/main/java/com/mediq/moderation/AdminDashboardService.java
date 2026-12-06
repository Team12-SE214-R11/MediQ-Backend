package com.mediq.moderation;

import com.mediq.moderation.dto.DashboardResponse;

/**
 * Service contract for the read-only administrative KPI dashboard (API-ADM-16, UC-ADM-014).
 */
public interface AdminDashboardService {

	/** Computes a point-in-time KPI snapshot without writing any audit entry. */
	DashboardResponse getDashboard();

}
