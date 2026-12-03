package com.mediq.auth.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mediq.security.Role;
import com.mediq.security.SecurityProperties;
import com.mediq.user.AccountStatus;
import com.mediq.user.UserAccountService;
import com.mediq.user.UserAccountService.AccountCredentialView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.boot.DefaultApplicationArguments;

@ExtendWith(MockitoExtension.class)
class AdminTwoFactorBootstrapTest {

	private static final String TEST_JWT_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

	@Mock
	private UserAccountService userAccountService;

	private final TotpService totpService = new TotpService();
	private final TotpSecretCipher cipher = new TotpSecretCipher(defaultProperties());

	@Test
	void skipsWhenTotpSecretIsBlank() {
		AdminTwoFactorBootstrap bootstrap = new AdminTwoFactorBootstrap(userAccountService, totpService, cipher, "   ");

		bootstrap.run(new DefaultApplicationArguments());

		verify(userAccountService, never()).findAdminCredentials();
		verify(userAccountService, never()).enableTwoFactor(any(), any());
	}

	@Test
	void rejectsInvalidBase32Secret() {
		AdminTwoFactorBootstrap bootstrap = new AdminTwoFactorBootstrap(userAccountService, totpService, cipher,
				"not-valid-base32-0189!");

		assertThatThrownBy(() -> bootstrap.run(new DefaultApplicationArguments()))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void encryptsAndEnablesTwoFactorForAdminWhenMissing() {
		UUID adminId = UUID.randomUUID();
		String secret = totpService.generateSecret();
		when(userAccountService.findAdminCredentials()).thenReturn(Optional.of(adminView(adminId, false, null)));
		AdminTwoFactorBootstrap bootstrap = new AdminTwoFactorBootstrap(userAccountService, totpService, cipher,
				" " + secret.toLowerCase() + " ");

		bootstrap.run(new DefaultApplicationArguments());

		ArgumentCaptor<String> encryptedCaptor = ArgumentCaptor.forClass(String.class);
		verify(userAccountService).enableTwoFactor(eq(adminId), encryptedCaptor.capture());
		assertThat(cipher.decrypt(encryptedCaptor.getValue())).isEqualTo(secret);
	}

	@Test
	void skipsUpdateWhenAdminAlreadyHasMatchingEncryptedSecret() {
		UUID adminId = UUID.randomUUID();
		String secret = totpService.generateSecret();
		String existingCiphertext = cipher.encrypt(secret);
		when(userAccountService.findAdminCredentials())
			.thenReturn(Optional.of(adminView(adminId, true, existingCiphertext)));
		AdminTwoFactorBootstrap bootstrap = new AdminTwoFactorBootstrap(userAccountService, totpService, cipher,
				secret);

		bootstrap.run(new DefaultApplicationArguments());

		verify(userAccountService, never()).enableTwoFactor(any(), any());
	}

	@Test
	void reEncryptsWhenConfiguredSecretChangesOrStoredCiphertextIsUnreadable() {
		UUID adminId = UUID.randomUUID();
		String secret = totpService.generateSecret();
		when(userAccountService.findAdminCredentials())
			.thenReturn(Optional.of(adminView(adminId, true, "v1:corrupted-ciphertext")));
		AdminTwoFactorBootstrap bootstrap = new AdminTwoFactorBootstrap(userAccountService, totpService, cipher,
				secret);

		bootstrap.run(new DefaultApplicationArguments());

		ArgumentCaptor<String> encryptedCaptor = ArgumentCaptor.forClass(String.class);
		verify(userAccountService).enableTwoFactor(eq(adminId), encryptedCaptor.capture());
		assertThat(cipher.decrypt(encryptedCaptor.getValue())).isEqualTo(secret);
	}

	private static SecurityProperties defaultProperties() {
		return new SecurityProperties(
				new SecurityProperties.Jwt(TEST_JWT_SECRET, Duration.ofMinutes(15), Duration.ofDays(7)),
				new SecurityProperties.Cookie(false), new SecurityProperties.Cors(List.of()));
	}

	private static AccountCredentialView adminView(UUID id, boolean twoFactorEnabled, String totpSecret) {
		return new AccountCredentialView(id, "admin@mediq.health", "admin", "Admin", Role.ADMIN,
				AccountStatus.ACTIVE, true, twoFactorEnabled, totpSecret, "hash", (short) 0, null, null, null);
	}

}
