package com.mediq.content;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/**
 * Searches the public Doctor Profiles for {@code GET /search}. {@code content} cannot read {@code doctor_profiles}
 * itself, so the module above implements this (same pattern as {@link AuthorSpecialtyLookup}).
 */
public interface DoctorSearchLookup {

	/**
	 * Visible profiles ({@code hidden = false}, BR-32) of ACTIVE accounts that hold the VERIFIED_DOCTOR role, whose
	 * name, username, specialty, title or workplace contains {@code q} ignoring case and diacritics, or whose name or
	 * specialty resembles it (a typo). Best match first, then newest.
	 *
	 * @param likeText {@code q} with LIKE wildcards escaped by {@code !}
	 */
	Page<DoctorHit> searchDoctors(String q, String likeText, Pageable pageable);

}
