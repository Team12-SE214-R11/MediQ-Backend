package com.mediq.user.internal;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.mediq.common.api.AppException;
import com.mediq.common.api.ImageInfo;
import com.mediq.common.storage.ImageVariantProcessor.ProcessedImage;
import com.mediq.common.storage.ImageVariantProcessor;
import com.mediq.common.storage.StorageAdapter;
import com.mediq.security.Role;
import com.mediq.user.AccountRepository;
import com.mediq.user.AccountRepository.AuthorView;
import com.mediq.user.AccountStatus;
import com.mediq.user.DoctorBadgeLookup.DoctorBadge;
import com.mediq.user.DoctorBadgeLookup;
import com.mediq.user.UserProfileService;
import com.mediq.user.dto.AdminProfile;
import com.mediq.user.dto.AuthorSummary;
import com.mediq.user.dto.PublicProfile;
import com.mediq.user.entity.Account;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

@Service
public class UserProfileServiceImpl implements UserProfileService {

	private static final Logger log = LoggerFactory.getLogger(UserProfileServiceImpl.class);

	/** Prefix kept in {@code accounts.avatar_key}; the UUID is the {@code imageId} of the avatar object set. */
	static final String AVATAR_PREFIX = "avatars/";
	static final String THUMBNAIL_FILE = "thumbnail.jpg";
	static final String DISPLAY_FILE = "display.jpg";
	private static final String JPEG = "image/jpeg";

	private final AccountRepository accountRepository;
	private final StorageAdapter storage;
	private final DoctorBadgeLookup doctorBadgeLookup;
	private final TransactionOperations transactions;

	public UserProfileServiceImpl(AccountRepository accountRepository, StorageAdapter storage,
			DoctorBadgeLookup doctorBadgeLookup, TransactionOperations transactions) {
		this.accountRepository = accountRepository;
		this.storage = storage;
		this.doctorBadgeLookup = doctorBadgeLookup;
		this.transactions = transactions;
	}

	@Override
	@Transactional(readOnly = true)
	public AdminProfile getAdminProfile(UUID accountId) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId)
			.filter(found -> found.getRole() == Role.ADMIN)
			.orElseThrow(AppException::notFound);
		return new AdminProfile(account.getId(), account.getUsername(), account.getDisplayName());
	}

	@Override
	@Transactional(readOnly = true)
	public PublicProfile getOwnProfile(UUID accountId) {
		return toProfile(requireMember(accountId));
	}

	@Override
	@Transactional
	public PublicProfile updateOwnProfile(UUID accountId, String displayName, String bio) {
		Account account = requireMember(accountId);
		account.changeDisplayName(displayName);
		if (bio != null) {
			account.changeBio(bio);
		}
		return toProfile(accountRepository.save(account));
	}

	@Override
	@Transactional(readOnly = true)
	public PublicProfile getPublicProfile(UUID userId) {
		return toProfile(requireMember(userId));
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, AuthorSummary> getAuthorSummaries(Collection<UUID> accountIds) {
		if (accountIds.isEmpty()) {
			return Map.of();
		}
		return accountRepository.findAuthorViews(accountIds).stream().collect(Collectors.toMap(AuthorView::getId, account -> {
			if (account.getStatus() == AccountStatus.DELETED) {
				return new AuthorSummary(account.getId(), account.getUsername(), account.getDisplayName(), null, false);
			}
			DoctorBadge badge = doctorBadgeLookup.badgeOf(account.getId(), account.getRole());
			return new AuthorSummary(account.getId(), account.getUsername(), account.getDisplayName(),
					avatarUrl(account.getAvatarKey()), badge.verifiedDoctor());
		}));
	}

	/**
	 * Not {@code @Transactional}: storage calls must not run inside a database transaction (code_conventions 4).
	 * Order: upload the new objects, switch the key in one short transaction, then purge the old ones. A failure
	 * before the switch removes the new objects again (NFR-10.6); a failed purge only leaves an unreferenced prefix.
	 */
	@Override
	public ImageInfo updateAvatar(UUID accountId, byte[] content) {
		ProcessedImage image = ImageVariantProcessor.process(content);

		UUID imageId = UUID.randomUUID();
		String prefix = AVATAR_PREFIX + imageId + "/";
		String originalFile = "original." + image.type().extension();

		String previousKey;
		try {
			storage.putPublic(prefix + originalFile, image.original(), image.type().contentType());
			storage.putPublic(prefix + DISPLAY_FILE, image.display(), JPEG);
			storage.putPublic(prefix + THUMBNAIL_FILE, image.thumbnail(), JPEG);
			previousKey = transactions.execute(status -> {
				Account account = requireMember(accountId);
				String previous = account.replaceAvatarKey(prefix);
				accountRepository.save(account);
				return previous;
			});
		}
		catch (RuntimeException ex) {
			removeQuietly(prefix);
			throw ex;
		}

		if (previousKey != null) {
			removeQuietly(previousKey);
		}
		return new ImageInfo(imageId, storage.publicUrl(prefix + originalFile), storage.publicUrl(prefix + DISPLAY_FILE),
				storage.publicUrl(prefix + THUMBNAIL_FILE));
	}

	/** Same ordering as the upload: the key is cleared in a short transaction, the objects are purged afterwards. */
	@Override
	public void deleteAvatar(UUID accountId) {
		String previousKey = transactions.execute(status -> {
			Account account = requireMember(accountId);
			String previous = account.replaceAvatarKey(null);
			if (previous != null) {
				accountRepository.save(account);
			}
			return previous;
		});
		if (previousKey != null) {
			removeQuietly(previousKey);
		}
	}

	/** An account that is missing, soft-deleted or the ADMIN has no member profile (BR-24). */
	private Account requireMember(UUID accountId) {
		Account account = accountRepository.findByIdAndDeletedAtIsNull(accountId).orElseThrow(AppException::notFound);
		if (account.getRole() == Role.ADMIN) {
			throw AppException.notFound();
		}
		return account;
	}

	private PublicProfile toProfile(Account account) {
		DoctorBadge badge = doctorBadgeLookup.badgeOf(account.getId(), account.getRole());
		return new PublicProfile(account.getId(), account.getUsername(), account.getDisplayName(),
				avatarUrl(account.getAvatarKey()), account.getBio(), badge.verifiedDoctor(), account.getStatus(),
				badge.doctorProfileUrl());
	}

	private String avatarUrl(String key) {
		return key == null ? null : storage.publicUrl(key + THUMBNAIL_FILE);
	}

	private void removeQuietly(String prefix) {
		try {
			storage.deletePublicPrefix(prefix);
		}
		catch (RuntimeException ex) {
			// Account ids are not logged with the key: the prefix is a random UUID and identifies no person.
			log.warn("Could not delete avatar objects under {}", prefix, ex);
		}
	}

}
