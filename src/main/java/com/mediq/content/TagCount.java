package com.mediq.content;

import java.util.UUID;

/** Number of active contents that carry one tag. */
public record TagCount(UUID tagId, long count) {
}
