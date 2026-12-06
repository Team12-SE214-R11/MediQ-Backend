package com.mediq.notification;

import java.util.UUID;

import com.mediq.notification.entity.Notification;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * JPA repository for {@link Notification} persistence (FR-09).
 */
public interface NotificationRepository extends JpaRepository<Notification, UUID> {
}
