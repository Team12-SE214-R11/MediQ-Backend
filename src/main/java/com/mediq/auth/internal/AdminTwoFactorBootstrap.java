package com.mediq.auth.internal;

import java.util.Optional;

import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountCredentialView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Synchronizes the configured {@code MEDIQ_ADMIN_TOTP_SECRET} onto an existing {@code ADMIN} account at startup so
 * the system administrator enforces 2FA immediately after database initialization/seeding (BR-02, UC-AUTH-003).
 */
@Component
class AdminTwoFactorBootstrap implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(AdminTwoFactorBootstrap.class);

	private final UserAccountService userAccountService;
	private final TotpService totpService;
	private final TotpSecretCipher totpSecretCipher;
	private final String configuredTotpSecret;

	AdminTwoFactorBootstrap(UserAccountService userAccountService, TotpService totpService,
			TotpSecretCipher totpSecretCipher,
			@Value("${mediq.security.admin.totp-secret:}") String configuredTotpSecret) {
		this.userAccountService = userAccountService;
		this.totpService = totpService;
		this.totpSecretCipher = totpSecretCipher;
		this.configuredTotpSecret = configuredTotpSecret;
	}

	/** Encrypts and persists the environment-configured TOTP secret onto the {@code ADMIN} account if out of sync. */
	@Override
	public void run(ApplicationArguments args) {
		if (configuredTotpSecret == null || configuredTotpSecret.isBlank()) {
			return;
		}
		String normalizedSecret = totpService.normalizeBase32Secret(configuredTotpSecret);

		Optional<AccountCredentialView> adminOpt = userAccountService.findAdminCredentials();
		if (adminOpt.isEmpty()) {
			return;
		}

		AccountCredentialView admin = adminOpt.get();
		if (admin.twoFactorEnabled() && matchesExistingSecret(admin.totpSecret(), normalizedSecret)) {
			return;
		}

		userAccountService.enableTwoFactor(admin.id(), totpSecretCipher.encrypt(normalizedSecret));
		log.info("Synchronized mandatory 2FA TOTP configuration for ADMIN account {}", admin.id());
	}

	private boolean matchesExistingSecret(String storedCiphertext, String expectedPlainSecret) {
		if (storedCiphertext == null) {
			return false;
		}
		try {
			return expectedPlainSecret.equals(totpSecretCipher.decrypt(storedCiphertext));
		}
		catch (RuntimeException ex) {
			// Re-encrypt if the stored ciphertext was encrypted with a previous key or corrupted.
			return false;
		}
	}

}
