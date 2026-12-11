package com.mediq.content;

import java.util.UUID;

/** A full-text hit: the content id and its relevance (higher is better). */
public interface SearchRow {

	UUID getId();

	double getRelevance();

}
