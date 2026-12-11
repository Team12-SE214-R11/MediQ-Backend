package com.mediq.user.internal;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.api.AuthorSummary;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.user.AccountRepository;
import com.mediq.user.AccountStatus;
import com.mediq.user.AuthorLookup;
import com.mediq.user.DoctorBadgeLookup;
import com.mediq.user.entity.Account;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthorLookupImpl implements AuthorLookup {

	private final AccountRepository accountRepository;
	private final StorageAdapter storage;
	private final DoctorBadgeLookup doctorBadgeLookup;

	public AuthorLookupImpl(AccountRepository accountRepository, StorageAdapter storage,
			DoctorBadgeLookup doctorBadgeLookup) {
		this.accountRepository = accountRepository;
		this.storage = storage;
		this.doctorBadgeLookup = doctorBadgeLookup;
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, AuthorSummary> findAuthors(Collection<UUID> accountIds) {
		Map<UUID, AuthorSummary> result = new HashMap<>();
		if (accountIds == null || accountIds.isEmpty()) {
			return result;
		}
		for (Account account : accountRepository.findAllById(new LinkedHashSet<>(accountIds))) {
			String avatarUrl = account.getAvatarKey() == null ? null
					: storage.publicUrl(account.getAvatarKey() + UserProfileServiceImpl.THUMBNAIL_FILE);
			boolean deleted = account.getStatus() == AccountStatus.DELETED;
			boolean verified = !deleted && doctorBadgeLookup.badgeOf(account.getId(), account.getRole()).verifiedDoctor();
			result.put(account.getId(), new AuthorSummary(account.getId(), account.getUsername(),
					account.getDisplayName(), avatarUrl, verified));
		}
		return result;
	}

}
