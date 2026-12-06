package com.acadelys.aia.search.application;

import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.candidate.infrastructure.CandidateRepository;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.infrastructure.JobRepository;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.domain.Skill;
import com.acadelys.aia.question.infrastructure.QuestionRepository;
import com.acadelys.aia.question.infrastructure.QuestionVersionRepository;
import com.acadelys.aia.question.infrastructure.SkillRepository;
import com.acadelys.aia.search.api.dto.SearchDtos.SearchHit;
import com.acadelys.aia.search.api.dto.SearchDtos.SearchResponse;
import com.acadelys.aia.search.application.SearchTextMatcher.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Global, cross-entity search for one organization (roadmap gap B2).
 *
 * <p>Reuses the existing org-scoped repository queries — the same predicates
 * that power the per-page lists — so a hit is only ever visible when the
 * caller's organization owns the row (tenant isolation, §11.4/§11.5). Results
 * are grouped by type in a fixed order (jobs, candidates, questions, skills);
 * each group is capped so slow typers get instant, deterministic feedback.</p>
 *
 * <p>A single-term query takes the direct database path: one {@code LIKE}
 * pattern per repository, wildcards escaped. A multi-term query takes the
 * ranked path instead: candidates are gathered per token, only rows matching
 * <em>every</em> token are kept (conjunctive full-text matching, see
 * {@link SearchTextMatcher}), and each group is ordered by relevance rather
 * than by insertion order.</p>
 */
@Service
public class SearchService {

    private static final int MAX_PER_GROUP = 20;

    /** Over-fetch factor applied before in-memory relevance ranking. */
    private static final int POOL_FACTOR = 4;

    /** Hard ceiling on the candidate pool per entity type. */
    private static final int MAX_POOL = 120;

    private final CandidateRepository candidateRepository;
    private final JobRepository jobRepository;
    private final QuestionRepository questionRepository;
    private final QuestionVersionRepository questionVersionRepository;
    private final SkillRepository skillRepository;

    public SearchService(CandidateRepository candidateRepository, JobRepository jobRepository,
            QuestionRepository questionRepository,
            QuestionVersionRepository questionVersionRepository, SkillRepository skillRepository) {
        this.candidateRepository = candidateRepository;
        this.jobRepository = jobRepository;
        this.questionRepository = questionRepository;
        this.questionVersionRepository = questionVersionRepository;
        this.skillRepository = skillRepository;
    }

    /** Cross-entity search; blank queries return no hits (never "list everything"). */
    public SearchResponse search(Long orgId, String rawQuery, int requestedLimit) {
        int limit = Math.min(Math.max(requestedLimit, 1), MAX_PER_GROUP);
        String query = rawQuery == null ? "" : rawQuery.trim();
        if (query.isBlank()) {
            return new SearchResponse(query, limit, List.of());
        }
        List<String> tokens = SearchTextMatcher.tokenize(query);
        if (tokens.size() <= 1) {
            return singleTermSearch(orgId, query, limit);
        }
        return multiTermSearch(orgId, query, tokens, limit);
    }

    // ------------------------------------------------------------- single term

    /** One LIKE pattern per repository; result order is the database order. */
    private SearchResponse singleTermSearch(Long orgId, String query, int limit) {
        String like = SearchTextMatcher.likePattern(query);

        List<SearchHit> hits = new ArrayList<>();
        hits.addAll(singleTermJobHits(orgId, like, limit));
        hits.addAll(singleTermCandidateHits(orgId, like, limit));
        hits.addAll(singleTermQuestionHits(orgId, like, limit));
        hits.addAll(singleTermSkillHits(orgId, like, limit));
        return new SearchResponse(query, limit, hits);
    }

    private List<SearchHit> singleTermJobHits(Long orgId, String like, int limit) {
        return jobRepository.search(orgId, null, like, false, PageRequest.of(0, limit)).stream()
                .map(job -> new SearchHit("job", job.getPublicId(), job.getTitle(), "",
                        job.getStatus().name()))
                .toList();
    }

    private List<SearchHit> singleTermCandidateHits(Long orgId, String like, int limit) {
        return candidateRepository.searchVisible(orgId, like, PageRequest.of(0, limit)).stream()
                .map(candidate -> new SearchHit("candidate", candidate.getPublicId(),
                        candidate.getFullName(), candidate.getEmail(), ""))
                .toList();
    }

    private List<SearchHit> singleTermQuestionHits(Long orgId, String like, int limit) {
        List<Question> questions =
                questionRepository.search(orgId, null, null, like, null, null, null,
                        PageRequest.of(0, limit)).getContent();
        if (questions.isEmpty()) {
            return List.of();
        }
        Map<Long, String> titles = latestTitles(
                questions.stream().map(Question::getId).toList());
        return questions.stream()
                .map(question -> new SearchHit("question", question.getPublicId(),
                        titles.get(question.getId()), typeName(question), ""))
                .toList();
    }

    private List<SearchHit> singleTermSkillHits(Long orgId, String like, int limit) {
        return skillRepository.search(orgId, like, false).stream().limit(limit)
                .map(skill -> new SearchHit("skill", skill.getPublicId(), skill.getName(),
                        skill.getCategory() == null ? "" : skill.getCategory(), ""))
                .toList();
    }

    // --------------------------------------------------------------- multi term

    /**
     * Conjunctive, relevance-ranked path: gather a candidate pool for each
     * token, keep only rows matching every token, then rank each type group.
     */
    private SearchResponse multiTermSearch(Long orgId, String query, List<String> tokens,
            int limit) {
        int pool = Math.min(limit * POOL_FACTOR, MAX_POOL);

        List<SearchHit> hits = new ArrayList<>();
        hits.addAll(rankedJobHits(orgId, tokens, limit, pool));
        hits.addAll(rankedCandidateHits(orgId, tokens, limit, pool));
        hits.addAll(rankedQuestionHits(orgId, tokens, limit, pool));
        hits.addAll(rankedSkillHits(orgId, tokens, limit, pool));
        return new SearchResponse(query, limit, hits);
    }

    private List<SearchHit> rankedJobHits(Long orgId, List<String> tokens, int limit, int pool) {
        Map<Long, Job> byId = new LinkedHashMap<>();
        for (String token : tokens) {
            jobRepository.search(orgId, null, SearchTextMatcher.likePattern(token), false,
                    PageRequest.of(0, pool)).forEach(job -> byId.putIfAbsent(job.getId(), job));
        }
        return rank(byId.values(), tokens,
                job -> new Field[] {new Field(job.getTitle(), 3),
                        new Field(job.getDescription(), 1)},
                limit).stream()
                .map(job -> new SearchHit("job", job.getPublicId(), job.getTitle(), "",
                        job.getStatus().name()))
                .toList();
    }

    private List<SearchHit> rankedCandidateHits(Long orgId, List<String> tokens, int limit,
            int pool) {
        Map<Long, Candidate> byId = new LinkedHashMap<>();
        for (String token : tokens) {
            candidateRepository.searchVisible(orgId, SearchTextMatcher.likePattern(token),
                    PageRequest.of(0, pool))
                    .forEach(candidate -> byId.putIfAbsent(candidate.getId(), candidate));
        }
        return rank(byId.values(), tokens,
                candidate -> new Field[] {new Field(candidate.getFullName(), 3),
                        new Field(candidate.getEmail(), 2)},
                limit).stream()
                .map(candidate -> new SearchHit("candidate", candidate.getPublicId(),
                        candidate.getFullName(), candidate.getEmail(), ""))
                .toList();
    }

    private List<SearchHit> rankedQuestionHits(Long orgId, List<String> tokens, int limit,
            int pool) {
        Map<Long, Question> byId = new LinkedHashMap<>();
        for (String token : tokens) {
            questionRepository.search(orgId, null, null, SearchTextMatcher.likePattern(token),
                            null, null, null, PageRequest.of(0, pool))
                    .getContent().forEach(question -> byId.putIfAbsent(question.getId(), question));
        }
        if (byId.isEmpty()) {
            return List.of();
        }
        Map<Long, String> titles = latestTitles(List.copyOf(byId.keySet()));
        return rank(byId.values(), tokens,
                question -> new Field[] {new Field(titles.get(question.getId()), 3),
                        new Field(typeName(question), 1)},
                limit).stream()
                .map(question -> new SearchHit("question", question.getPublicId(),
                        titles.get(question.getId()), typeName(question), ""))
                .toList();
    }

    private List<SearchHit> rankedSkillHits(Long orgId, List<String> tokens, int limit,
            int pool) {
        Map<Long, Skill> byId = new LinkedHashMap<>();
        for (String token : tokens) {
            skillRepository.search(orgId, SearchTextMatcher.likePattern(token), false)
                    .forEach(skill -> byId.putIfAbsent(skill.getId(), skill));
        }
        return rank(byId.values(), tokens,
                skill -> new Field[] {new Field(skill.getName(), 3),
                        new Field(skill.getCategory(), 1)},
                limit).stream()
                .map(skill -> new SearchHit("skill", skill.getPublicId(), skill.getName(),
                        skill.getCategory() == null ? "" : skill.getCategory(), ""))
                .toList();
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Drops rows that do not match every token, then orders the remainder by
     * relevance and caps the group. The sort is stable, so equally relevant
     * rows keep the order the database returned.
     */
    private static <T> List<T> rank(Iterable<T> pool, List<String> tokens,
            Function<T, Field[]> fields, int limit) {
        List<T> candidates = new ArrayList<>();
        pool.forEach(candidates::add);
        return candidates.stream()
                .map(value -> new Scored<>(value,
                        SearchTextMatcher.score(tokens, fields.apply(value))))
                .filter(scored -> scored.score() > 0)
                .sorted(Comparator.comparingInt(Scored<T>::score).reversed())
                .limit(limit)
                .map(Scored::value)
                .toList();
    }

    private record Scored<T>(T value, int score) {
    }

    /** Latest-version titles for a batch of questions (one query, no N+1). */
    private Map<Long, String> latestTitles(List<Long> questionIds) {
        return questionVersionRepository.findByQuestionIdInOrderByVersionNoDesc(questionIds)
                .stream()
                .collect(Collectors.toMap(QuestionVersion::getQuestionId,
                        QuestionVersion::getTitle, (first, ignored) -> first,
                        LinkedHashMap::new));
    }

    private static String typeName(Question question) {
        return question.getType() == null ? "" : question.getType().name();
    }
}
