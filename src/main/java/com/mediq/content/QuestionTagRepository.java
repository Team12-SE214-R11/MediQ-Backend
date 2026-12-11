package com.mediq.content;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.mediq.content.entity.QuestionTag;
import com.mediq.content.entity.QuestionTagId;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface QuestionTagRepository extends JpaRepository<QuestionTag, QuestionTagId> {

	/** Tags of many questions in one query, each question's tags by name. */
	@Query("""
			select new com.mediq.content.TagRow(qt.id.questionId, t.id, t.name)
			from QuestionTag qt, Tag t
			where t.id = qt.id.tagId and qt.id.questionId in :ids
			order by t.name asc, t.id asc
			""")
	List<TagRow> findTagRows(@Param("ids") Collection<UUID> ids);

	@Query("select qt.id.tagId from QuestionTag qt where qt.id.questionId = :questionId")
	List<UUID> findTagIds(@Param("questionId") UUID questionId);

	@Modifying(flushAutomatically = true)
	@Query("delete from QuestionTag qt where qt.id.questionId = :questionId and qt.id.tagId in :tagIds")
	int deleteTags(@Param("questionId") UUID questionId, @Param("tagIds") Collection<UUID> tagIds);

	/** Active questions per tag, for the tag list (BR-11: deleted questions do not count). */
	@Query("""
			select new com.mediq.content.TagCount(qt.id.tagId, count(qt))
			from QuestionTag qt, Question q
			where q.id = qt.id.questionId and q.deletedAt is null and qt.id.tagId in :tagIds
			group by qt.id.tagId
			""")
	List<TagCount> countActiveByTag(@Param("tagIds") Collection<UUID> tagIds);

}
