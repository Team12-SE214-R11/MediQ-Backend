package com.mediq.notification;

import java.util.UUID;

import com.mediq.common.api.CursorPaginationResponse;
import com.mediq.common.api.CursorQuery;
import com.mediq.notification.NotificationService.Filter;
import com.mediq.notification.dto.MarkAllReadResponse;
import com.mediq.notification.dto.MarkReadResponse;
import com.mediq.notification.dto.NotificationItem;
import com.mediq.notification.dto.UnreadCountResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/notifications")
@PreAuthorize("hasAnyRole('NORMAL_USER', 'VERIFIED_DOCTOR')")
public class NotificationController {

	private final NotificationService notifications;

	public NotificationController(NotificationService notifications) {
		this.notifications = notifications;
	}

	@GetMapping
	public CursorPaginationResponse<NotificationItem> listNotifications(@AuthenticationPrincipal Jwt jwt,
			@RequestParam(defaultValue = "ALL") Filter status, @Valid CursorQuery query) {
		return notifications.listNotifications(UUID.fromString(jwt.getSubject()), status, query);
	}

	@GetMapping("/unread-count")
	public UnreadCountResponse getUnreadNotificationCount(@AuthenticationPrincipal Jwt jwt) {
		return notifications.getUnreadCount(UUID.fromString(jwt.getSubject()));
	}

	@PatchMapping("/{notificationId}/read")
	public MarkReadResponse markNotificationAsRead(@AuthenticationPrincipal Jwt jwt,
			@PathVariable @Pattern(regexp = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}") String notificationId) {
		return notifications.markRead(UUID.fromString(jwt.getSubject()), UUID.fromString(notificationId));
	}

	@PostMapping("/read-all")
	public MarkAllReadResponse markAllNotificationsAsRead(@AuthenticationPrincipal Jwt jwt) {
		return notifications.markAllRead(UUID.fromString(jwt.getSubject()));
	}
}
