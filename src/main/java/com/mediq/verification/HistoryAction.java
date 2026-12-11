package com.mediq.verification;

/** Matches {@code chk_verification_history_entries_action} and the wire values of the history API. */
public enum HistoryAction {
	SUBMITTED,
	APPROVED,
	REJECTED,
	REVOKED,
	CANCELLED,
	REOPENED
}
