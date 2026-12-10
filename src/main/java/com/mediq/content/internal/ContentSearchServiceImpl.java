package com.mediq.content.internal;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.mediq.common.api.AuthorSummary;
import com.mediq.common.api.PageQuery;
import com.mediq.common.api.PaginationResponse;
import com.mediq.content.ArticleRepository;
import com.mediq.content.ArticleTagRepository;
import com.mediq.content.ContentSearchService;
import com.mediq.content.QuestionRepository;
import com.mediq.content.QuestionTagRepository;
import com.mediq.content.SearchRow;
import com.mediq.content.TagRow;
import com.mediq.content.dto.SearchHit;
import com.mediq.content.dto.TagSummary;
import com.mediq.content.entity.Article;
import com.mediq.content.entity.Question;
import com.mediq.user.AuthorLookup;

import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ContentSearchServiceImpl implements ContentSearchService {

	private final QuestionRepository questions;
	private final ArticleRepository articles;
	private final QuestionTagRepository questionTags;
	private final ArticleTagRepository articleTags;
	private final AuthorLookup authorLookup;

	public ContentSearchServiceImpl(QuestionRepository questions, ArticleRepository articles,
			QuestionTagRepository questionTags, ArticleTagRepository articleTags, AuthorLookup authorLookup) {
		this.questions = questions;
		this.articles = articles;
		this.questionTags = questionTags;
		this.articleTags = articleTags;
		this.authorLookup = authorLookup;
	}

	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<SearchHit> searchQuestions(String q, PageQuery query) {
		Page<SearchRow> page = questions.search(q, ContentText.escapeLike(q), query.toPageable());
		List<UUID> ids = page.getContent().stream().map(SearchRow::getId).toList();
		Map<UUID, Question> byId = questions.findAllById(ids)
			.stream()
			.collect(Collectors.toMap(Question::getId, Function.identity()));
		Map<UUID, AuthorSummary> authors = authorLookup
			.findAuthors(byId.values().stream().map(Question::getAuthorId).collect(Collectors.toSet()));
		Map<UUID, List<TagSummary>> tags = tagsOf(ids.isEmpty() ? List.of() : questionTags.findTagRows(ids));
		return PaginationResponse.from(page, row -> {
			Question question = byId.get(row.getId());
			return SearchHit.content(SearchHit.ResultType.QUESTION, row.getId(), row.getRelevance(),
					question.getTitle(), ContentText.excerpt(question.getBody()), authors.get(question.getAuthorId()),
					tags.getOrDefault(row.getId(), List.of()), question.getCreatedAt());
		});
	}

	@Override
	@Transactional(readOnly = true)
	public PaginationResponse<SearchHit> searchArticles(String q, PageQuery query) {
		Page<SearchRow> page = articles.search(q, ContentText.escapeLike(q), query.toPageable());
		List<UUID> ids = page.getContent().stream().map(SearchRow::getId).toList();
		Map<UUID, Article> byId = articles.findAllById(ids)
			.stream()
			.collect(Collectors.toMap(Article::getId, Function.identity()));
		Map<UUID, AuthorSummary> authors = authorLookup
			.findAuthors(byId.values().stream().map(Article::getAuthorId).collect(Collectors.toSet()));
		Map<UUID, List<TagSummary>> tags = tagsOf(ids.isEmpty() ? List.of() : articleTags.findTagRows(ids));
		return PaginationResponse.from(page, row -> {
			Article article = byId.get(row.getId());
			return SearchHit.content(SearchHit.ResultType.ARTICLE, row.getId(), row.getRelevance(),
					article.getTitle(), ContentText.excerpt(article.getBody()), authors.get(article.getAuthorId()),
					tags.getOrDefault(row.getId(), List.of()), article.getCreatedAt());
		});
	}

	private static Map<UUID, List<TagSummary>> tagsOf(List<TagRow> rows) {
		Map<UUID, List<TagSummary>> result = new HashMap<>();
		for (TagRow row : rows) {
			result.computeIfAbsent(row.contentId(), id -> new java.util.ArrayList<>())
				.add(new TagSummary(row.tagId(), row.name()));
		}
		return result;
	}

}
