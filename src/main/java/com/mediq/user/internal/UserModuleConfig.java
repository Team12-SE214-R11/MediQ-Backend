package com.mediq.user.internal;

import com.mediq.user.DoctorBadgeLookup;
import com.mediq.user.DoctorBadgeLookup.DoctorBadge;
import com.mediq.security.Role;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class UserModuleConfig {

	/**
	 * Fallback until the {@code verification} module provides the real lookup: the badge follows the role (the role is
	 * VERIFIED_DOCTOR exactly while a verification is APPROVED) and no Doctor Profile link is returned.
	 */
	@Bean
	@ConditionalOnMissingBean(DoctorBadgeLookup.class)
	DoctorBadgeLookup roleBasedDoctorBadgeLookup() {
		return (accountId, role) -> new DoctorBadge(role == Role.VERIFIED_DOCTOR, null);
	}

}
