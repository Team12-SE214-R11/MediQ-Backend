package com.mediq.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mediq.content.ArticleRepository;
import com.mediq.content.QuestionRepository;
import com.mediq.content.SearchRow;
import com.mediq.content.TagRepository;
import com.mediq.content.entity.Article;
import com.mediq.content.entity.Question;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Queries of the content module against real PostgreSQL (unaccent, tsvector, triggers). */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Testcontainers
class ContentRepositoryIntegrationTest {

	@Container
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
	}

	@Autowired
	private QuestionRepository questions;

	@Autowired
	private ArticleRepository articles;

	@Autowired
	private TagRepository tags;

	@Autowired
	private EntityManager entityManager;

	@Autowired
	private JdbcTemplate sql;

	@Test
	void keywordWithoutDiacriticsFindsTheAccentedArticle() {
		UUID author = insertAccount();
		UUID hit = insertArticle(author, "Hướng dẫn kiểm soát tăng huyết áp", "Chế độ ăn giảm muối.");
		insertArticle(author, "Chăm sóc da mùa khô", "Dưỡng ẩm mỗi ngày.");
		UUID deleted = insertArticle(author, "Tăng huyết áp ở người cao tuổi", "Nội dung đã xoá.");
		sql.update("update articles set status = 'DELETED', deleted_at = now(), delete_reason = 'USER_DELETED' where id = ?",
				deleted);

		var page = articles.search("tang huyet ap", "tang huyet ap", PageRequest.of(0, 20));

		assertThat(page.getContent()).extracting(SearchRow::getId).containsExactly(hit);
		assertThat(page.getContent().get(0).getRelevance()).isPositive();
	}

	@Test
	void anArticleIsFoundByItsTagNameOrItsAuthorNameWithoutDiacritics() {
		UUID author = insertAccount();
		sql.update("update accounts set display_name = 'Bác sĩ Nguyễn Thị Lan' where id = ?", author);
		UUID article = insertArticle(author, "Hướng dẫn chung", "Nội dung không chứa từ khoá.");
		UUID tag = UUID.randomUUID();
		sql.update("insert into tags (id, name) values (?, 'Tim mạch')", tag);
		sql.update("insert into article_tags (article_id, tag_id) values (?, ?)", article, tag);

		assertThat(articles.search("tim mach", "tim mach", PageRequest.of(0, 20)).getContent())
			.extracting(SearchRow::getId)
			.containsExactly(article);
		assertThat(articles.search("nguyen thi lan", "nguyen thi lan", PageRequest.of(0, 20)).getContent())
			.extracting(SearchRow::getId)
			.containsExactly(article);

		sql.update("update tags set deleted_at = now() where id = ?", tag);
		assertThat(articles.search("tim mach", "tim mach", PageRequest.of(0, 20)).getContent()).isEmpty();
	}

	@Test
	void aPartialTitleWordMatchesThroughTheTrigramIndex() {
		UUID author = insertAccount();
		UUID hit = insertQuestion(author, "Đau đầu kéo dài nhiều ngày", "Tôi bị đau đầu.", Instant.now());

		var page = questions.search("dau dau ke", "dau dau ke", PageRequest.of(0, 20));

		assertThat(page.getContent()).extracting(SearchRow::getId).contains(hit);
	}

	@Test
	void aMisspelledKeywordStillFindsTheTitleThroughTrigramWordSimilarity() {
		UUID author = insertAccount();
		UUID hit = insertQuestion(author, "Tăng huyết áp ở người lớn tuổi", "Tôi hay chóng mặt.", Instant.now());
		insertQuestion(author, "Chăm sóc da mùa khô", "Dưỡng ẩm mỗi ngày.", Instant.now());

		var page = questions.search("tang huyat ap", "tang huyat ap", PageRequest.of(0, 20));

		assertThat(page.getContent()).extracting(SearchRow::getId).containsExactly(hit);
		assertThat(page.getContent().get(0).getRelevance()).isPositive();
	}

	@Test
	void tagsAreRankedAndMatchedWithoutDiacriticsOrWithATypo() {
		UUID heart = UUID.randomUUID();
		UUID skin = UUID.randomUUID();
		UUID gone = UUID.randomUUID();
		sql.update("insert into tags (id, name) values (?, 'Tim mạch')", heart);
		sql.update("insert into tags (id, name) values (?, 'Da liễu')", skin);
		sql.update("insert into tags (id, name, deleted_at) values (?, 'Tim mạch cũ', now())", gone);

		assertThat(tags.searchRanked("tim mach", "tim mach", PageRequest.of(0, 20)).getContent())
			.extracting(SearchRow::getId)
			.containsExactly(heart);
		assertThat(tags.searchRanked("tim mahc", "tim mahc", PageRequest.of(0, 20)).getContent())
			.extracting(SearchRow::getId)
			.containsExactly(heart);
		assertThat(tags.searchRanked("%", "!%", PageRequest.of(0, 20)).getContent()).isEmpty();
	}

	@Test
	void aWeaklySimilarTagIsNotATypoMatch() {
		UUID nutrition = UUID.randomUUID();
		sql.update("insert into tags (id, name) values (?, 'Dinh dưỡng')", nutrition);

		// Trigram similarity of "dai thao duong" and "dinh duong" is only 0.33: unrelated, not a typo.
		assertThat(tags.searchRanked("dai thao duong", "dai thao duong", PageRequest.of(0, 20)).getContent())
			.isEmpty();
		// A real typo of the same name still matches.
		assertThat(tags.searchRanked("dinh duog", "dinh duog", PageRequest.of(0, 20)).getContent())
			.extracting(SearchRow::getId)
			.containsExactly(nutrition);
	}

	@Test
	void likeWildcardsInTheKeywordAreLiteral() {
		UUID author = insertAccount();
		insertQuestion(author, "Đau đầu", "Nội dung", Instant.now());

		var page = questions.search("%", "!%", PageRequest.of(0, 20));

		assertThat(page.getContent()).isEmpty();
	}

	@Test
	void cursorPagesNeverRepeatOrSkipRowsWithTheSameTimestamp() {
		UUID author = insertAccount();
		Instant tie = Instant.parse("2026-12-08T03:00:00Z");
		List<UUID> inserted = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			inserted.add(insertQuestion(author, "Câu hỏi " + i, "Nội dung", tie));
		}
		inserted.add(insertQuestion(author, "Câu hỏi cũ", "Nội dung", tie.minusSeconds(60)));
		// Only this test's author is asserted, so rows from other tests or the dev seed cannot break the check.
		// The expected order comes from PostgreSQL itself, which sorts uuid as unsigned bytes.
		List<UUID> expected = sql.queryForList("""
				select id from questions
				where author_id = ? and deleted_at is null
				order by created_at desc, id desc
				""", UUID.class, author);

		List<UUID> seen = new ArrayList<>();
		List<UUID> seenForAuthor = new ArrayList<>();
		List<Question> page = questions.findFeed(Limit.of(2));
		while (!page.isEmpty()) {
			for (Question question : page) {
				seen.add(question.getId());
				if (author.equals(question.getAuthorId())) {
					seenForAuthor.add(question.getId());
				}
			}
			Question last = page.get(page.size() - 1);
			page = questions.findFeedAfter(last.getCreatedAt(), last.getId(), Limit.of(2));
		}

		assertThat(seen).doesNotHaveDuplicates();
		assertThat(expected).hasSize(6).containsExactlyInAnyOrderElementsOf(inserted);
		assertThat(seenForAuthor).containsExactlyElementsOf(expected);
	}

	@Test
	void authorFeedsReturnOnlyThatAuthorsActiveArticlesAndPageWithoutRepeats() {
		UUID author = insertAccount();
		UUID other = insertAccount();
		UUID tag = UUID.randomUUID();
		sql.update("insert into tags (id, name) values (?, 'Nội khoa')", tag);
		UUID first = insertArticle(author, "A1", "b");
		UUID second = insertArticle(author, "A2", "b");
		UUID deleted = insertArticle(author, "A3", "b");
		insertArticle(other, "B1", "b");
		sql.update("update articles set status = 'DELETED', deleted_at = now(), delete_reason = 'USER_DELETED' where id = ?", deleted);
		sql.update("insert into article_tags (article_id, tag_id) values (?, ?)", second, tag);

		List<Article> page = articles.findFeedByAuthor(author, Limit.of(1));
		assertThat(page).hasSize(1);
		List<Article> next = articles.findFeedByAuthorAfter(author, page.get(0).getCreatedAt(), page.get(0).getId(),
				Limit.of(5));
		assertThat(java.util.stream.Stream.concat(page.stream(), next.stream()).map(Article::getId))
			.containsExactlyInAnyOrder(first, second);
		assertThat(articles.findFeedByAuthorAndTag(author, tag, Limit.of(5))).extracting(Article::getId)
			.containsExactly(second);
		assertThat(articles.findFeedByAuthorAndTagAfter(author, tag, java.time.Instant.now().plusSeconds(60),
				UUID.randomUUID(), Limit.of(5))).extracting(Article::getId).containsExactly(second);
	}

	@Test
	void savingTheSameTextStillStampsUpdatedAt() {
		UUID author = insertAccount();
		UUID id = insertQuestion(author, "Đau bụng", "Nội dung", Instant.now());
		entityManager.clear();
		assertThat(questions.findById(id)).get().extracting(Question::getUpdatedAt).isNull();

		questions.saveText(id, "Đau bụng", "Nội dung");

		assertThat(questions.findById(id)).get().extracting(Question::getUpdatedAt).isNotNull();
	}

	private UUID insertAccount() {
		UUID id = UUID.randomUUID();
		sql.update("""
				insert into accounts (id, email, username, display_name, password_hash)
				values (?, ?, ?, 'Synthetic user', 'unused-hash')
				""", id, id + "@example.test", "fixture." + id);
		return id;
	}

	private UUID insertArticle(UUID authorId, String title, String body) {
		UUID id = UUID.randomUUID();
		sql.update("insert into articles (id, author_id, title, body) values (?, ?, ?, ?)", id, authorId, title, body);
		return id;
	}

	private UUID insertQuestion(UUID authorId, String title, String body, Instant createdAt) {
		UUID id = UUID.randomUUID();
		sql.update("insert into questions (id, author_id, title, body, created_at) values (?, ?, ?, ?, ?)", id,
				authorId, title, body, Timestamp.from(createdAt));
		return id;
	}

}
