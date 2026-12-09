package com.mediq.content.internal;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.ArticleTagRepository;
import com.mediq.content.QuestionTagRepository;
import com.mediq.content.TagCount;
import com.mediq.content.TagRepository;
import com.mediq.content.TagService;
import com.mediq.content.dto.TagItem;
import com.mediq.content.entity.Tag;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TagServiceImpl implements TagService {

	private final TagRepository tags;
	private final QuestionTagRepository questionTags;
	private final ArticleTagRepository articleTags;

	public TagServiceImpl(TagRepository tags, QuestionTagRepository questionTags, ArticleTagRepository articleTags) {
		this.tags = tags;
		this.questionTags = questionTags;
		this.articleTags = articleTags;
	}

	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<TagItem> list(String q, PageQuery query) {
		var pageable = query.toPageable(Sort.by("name").ascending().and(Sort.by("id").ascending()));
		Page<Tag> page = q == null || q.isBlank() ? tags.findByDeletedAtIsNull(pageable)
				: tags.searchActive(ContentText.escapeLike(q), pageable);

		List<UUID> ids = page.getContent().stream().map(Tag::getId).toList();
		Map<UUID, Long> counts = new HashMap<>();
		if (!ids.isEmpty()) {
			for (TagCount count : questionTags.countActiveByTag(ids)) {
				counts.merge(count.tagId(), count.count(), Long::sum);
			}
			for (TagCount count : articleTags.countActiveByTag(ids)) {
				counts.merge(count.tagId(), count.count(), Long::sum);
			}
		}
		return PaginationResponse.from(page,
				tag -> new TagItem(tag.getId(), tag.getName(), counts.getOrDefault(tag.getId(), 0L), tag.getCreatedAt()));
	}

}
