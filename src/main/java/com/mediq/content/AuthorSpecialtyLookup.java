package com.mediq.content;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Specialty from the Doctor Profile of authors who are verified doctors right now (BR-05); implemented above. */
public interface AuthorSpecialtyLookup {

	/** Only accounts that currently hold the VERIFIED_DOCTOR role and have a profile appear in the map. */
	Map<UUID, String> specialtyOf(Collection<UUID> accountIds);

}
