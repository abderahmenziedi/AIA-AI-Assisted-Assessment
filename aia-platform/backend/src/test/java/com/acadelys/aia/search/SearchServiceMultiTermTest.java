package com.acadelys.aia.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acadelys.aia.candidate.infrastructure.CandidateRepository;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.domain.JobStatus;
import com.acadelys.aia.job.infrastructure.JobRepository;
import com.acadelys.aia.question.infrastructure.QuestionRepository;
import com.acadelys.aia.question.infrastructure.QuestionVersionRepository;
import com.acadelys.aia.question.infrastructure.SkillRepository;
import com.acadelys.aia.search.api.dto.SearchDtos.SearchHit;
import com.acadelys.aia.search.api.dto.SearchDtos.SearchResponse;
import com.acadelys.aia.search.application.SearchService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/**
 * Multi-term (conjunctive, relevance-ranked) behaviour of global search
 * (roadmap gap B2). Complements {@link SearchServiceTest}, which pins the
 * single-term database path.
 */
class SearchServiceMultiTermTest {

    private static final Long ORG = 42L;

    private final CandidateRepository candidateRepository = mock(CandidateRepository.class);
    private final JobRepository jobRepository = mock(JobRepository.class);
    private final QuestionRepository questionRepository = mock(QuestionRepository.class);
    private final QuestionVersionRepository questionVersionRepository =
            mock(QuestionVersionRepository.class);
    private final SkillRepository skillRepository = mock(SkillRepository.class);
    private SearchService service;

    @BeforeEach
    void setUp() {
        service = new SearchService(candidateRepository, jobRepository,
                questionRepository, questionVersionRepository, skillRepository);
        when(jobRepository.search(anyLong(), any(), any(), anyBoolean(), any()))
                .thenReturn(new PageImpl<>(List.of()));
        when(candidateRepository.searchVisible(anyLong(), any(), any()))
                .thenReturn(new PageImpl<>(List.of()));
        when(questionRepository.search(anyLong(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of()));
        when(questionVersionRepository.findByQuestionIdInOrderByVersionNoDesc(any()))
                .thenReturn(List.of());
        when(skillRepository.search(anyLong(), any(), anyBoolean())).thenReturn(List.of());
    }

    private static Job job(long id, String publicId, String title, String description) {
        Job job = mock(Job.class);
        when(job.getId()).thenReturn(id);
        when(job.getPublicId()).thenReturn(publicId);
        when(job.getTitle()).thenReturn(title);
        when(job.getDescription()).thenReturn(description);
        when(job.getStatus()).thenReturn(JobStatus.OPEN);
        return job;
    }

    private void stubToken(String token, Job... jobs) {
        when(jobRepository.search(eq(ORG), eq(null), eq("%" + token + "%"), eq(false),
                any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(jobs)));
    }

    @Test
    void multiTermQueryRequiresEveryToken() {
        Job matchesBoth = job(1L, "01BOTH", "Senior Java Engineer", "");
        Job matchesOne = job(2L, "01ONE", "Java Developer", "junior, no lead duties");
        stubToken("java", matchesBoth, matchesOne);
        stubToken("senior", matchesBoth);

        SearchResponse response = service.search(ORG, "java senior", 8);

        assertThat(response.query()).isEqualTo("java senior");
        assertThat(response.hits()).extracting(SearchHit::id).containsExactly("01BOTH");
    }

    @Test
    void multiTermResultsAreOrderedByRelevance() {
        // "Senior Java" scores higher on the title than a bare "Java" plus a
        // description mention of "senior".
        Job titleMatch = job(1L, "01TITLE", "Senior Java", "");
        Job descriptionMatch = job(2L, "01DESC", "Java", "senior engineer");
        stubToken("java", titleMatch, descriptionMatch);
        stubToken("senior", titleMatch, descriptionMatch);

        SearchResponse response = service.search(ORG, "java senior", 8);

        assertThat(response.hits()).extracting(SearchHit::id)
                .containsExactly("01TITLE", "01DESC");
    }

    @Test
    void multiTermQueryQueriesTheRepositoryOncePerToken() {
        stubToken("java");
        stubToken("senior");

        service.search(ORG, "java senior", 8);

        verify(jobRepository, times(2)).search(eq(ORG), eq(null), any(String.class), eq(false),
                any(PageRequest.class));
    }

    @Test
    void singleTermQueryKeepsUsingTheDirectDatabasePath() {
        stubToken("java", job(1L, "01JOB", "Java Backend", ""));

        SearchResponse response = service.search(ORG, "Java", 8);

        assertThat(response.hits()).extracting(SearchHit::id).containsExactly("01JOB");
        // Exactly one call, with the escaped single pattern.
        verify(jobRepository, times(1)).search(eq(ORG), eq(null), eq("%java%"), eq(false),
                any(PageRequest.class));
    }

    @Test
    void multiTermRespectsTheGroupCap() {
        Job a = job(1L, "01A", "Java Senior", "");
        Job b = job(2L, "01B", "Java Senior", "");
        Job c = job(3L, "01C", "Java Senior", "");
        stubToken("java", a, b, c);
        stubToken("senior", a, b, c);

        SearchResponse response = service.search(ORG, "java senior", 2);

        assertThat(response.hits()).hasSize(2);
    }
}
