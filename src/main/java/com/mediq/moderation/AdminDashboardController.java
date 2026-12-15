package com.mediq.moderation;

import com.mediq.moderation.dto.DashboardResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only KPI dashboard endpoint under {@code /api/v1/admin/dashboard} (API-ADM-16, UC-ADM-014).
 */
@RestController
@RequestMapping("/admin/dashboard")
@PreAuthorize("hasRole('ADMIN')")
public class AdminDashboardController {

	private final AdminDashboardService adminDashboardService;

	/** Creates the controller backed by {@link AdminDashboardService}. */
	public AdminDashboardController(AdminDashboardService adminDashboardService) {
		this.adminDashboardService = adminDashboardService;
	}

	/** Returns point-in-time platform KPIs and admin navigation shortcuts (API-ADM-16). */
	@GetMapping
	public DashboardResponse getDashboard() {
		return adminDashboardService.getDashboard();
	}

}
