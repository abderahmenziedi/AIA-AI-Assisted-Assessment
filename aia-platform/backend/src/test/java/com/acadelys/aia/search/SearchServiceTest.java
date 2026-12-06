package com.acadelys.aia.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.candidate.infrastructure.CandidateRepository;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.domain.JobStatus;
import com.acadelys.aia.job.infrastructure.JobRepository;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.domain.Skill;
import com.acadelys.aia.question.infrastructure.QuestionRepository;
import com.acadelys.aia.question.infrastructure.QuestionVersionRepository;
import com.acadelys.aia.question.infrastructure.SkillRepository;
import com.acadelys.aia.search.api.dto.SearchDtos.SearchHit;
import com.acadelys.aia.search.api.dto.SearchDtos.SearchResponse;
import com.acadelys.aia.search.application.SearchService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/**
 * Global search orchestration (roadmap gap B2). Guarantees under test:
 * tenant scoping reaches every repository call, queries are LIKE-escaped,
 * blank input yields no hits, and each type group is capped by the limit.
 */
class SearchServiceTest {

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
        // Default empty pages; individual tests stub specific matches.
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

    @Test
    void blankQueryReturnsNoHits() {
        SearchResponse response = service.search(ORG, "   ", 8);

        assertThat(response.hits()).isEmpty();
    }

    @Test
    void aggregatesTypedHitsInStableOrder() {
        Job job = mock(Job.class);
        when(job.getPublicId()).thenReturn("01JOB");
        when(job.getTitle()).thenReturn("Java Backend");
        when(job.getStatus()).thenReturn(JobStatus.OPEN);
        when(jobRepository.search(eq(ORG), eq(null), eq("%java%"), eq(false),
                any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(job)));

        Candidate candidate = mock(Candidate.class);
        when(candidate.getPublicId()).thenReturn("01CAND");
        when(candidate.getFullName()).thenReturn("Java Durai");
        when(candidate.getEmail()).thenReturn("java@example.com");
        when(candidateRepository.searchVisible(eq(ORG), eq("%java%"), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(candidate)));

        Question question = mock(Question.class);
        when(question.getId()).thenReturn(7L);
        when(question.getPublicId()).thenReturn("01QST");
        when(question.getType()).thenReturn(QuestionType.QROC);
        when(questionRepository.search(eq(ORG), eq(null), eq(null), eq("%java%"), eq(null),
                eq(null), eq(null), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of(question)));

        QuestionVersion version = mock(QuestionVersion.class);
        when(version.getQuestionId()).thenReturn(7L);
        when(version.getTitle()).thenReturn("Java concurrency QROC");
        when(questionVersionRepository.findByQuestionIdInOrderByVersionNoDesc(List.of(7L)))
                .thenReturn(List.of(version));

        Skill skill = mock(Skill.class);
        when(skill.getPublicId()).thenReturn("01SKL");
        when(skill.getName()).thenReturn("Java");
        when(skill.getCategory()).thenReturn("Backend");
        when(skillRepository.search(eq(ORG), eq("%java%"), eq(false)))
                .thenReturn(List.of(skill));

        SearchResponse response = service.search(ORG, "Java", 8);

        assertThat(response.query()).isEqualTo("Java");
        assertThat(response.hits()).map(SearchHit::type)
                .containsExactly("job", "candidate", "question", "skill");
        assertThat(response.hits()).extracting(SearchHit::id)
                .containsExactly("01JOB", "01CAND", "01QST", "01SKL");
        assertThat(response.hits().get(0).badge()).isEqualTo("OPEN");
        assertThat(response.hits().get(1).detail()).isEqualTo("java@example.com");
        assertThat(response.hits().get(2).title()).isEqualTo("Java concurrency QROC");
        assertThat(response.hits().get(2).detail()).isEqualTo("QROC");
        assertThat(response.hits().get(3).detail()).isEqualTo("Backend");
    }

    @Test
    void escapesLikeWildcardsSoSearchIsAlwaysLiteral() {
        Skill skill = mock(Skill.class);
        when(skillRepository.search(eq(ORG), any(String.class), eq(false)))
                .thenReturn(List.of(skill));

        service.search(ORG, "100_%", 8);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(skillRepository).search(eq(ORG), captor.capture(), eq(false));
        assertThat(captor.getValue()).isEqualTo("%100\\_\\%%");
    }

    @Test
    void capsEachTypeGroupAtTheLimit() {
        when(skillRepository.search(eq(ORG), any(String.class), eq(false)))
                .thenReturn(List.of(mock(Skill.class), mock(Skill.class), mock(Skill.class)));

        SearchResponse response = service.search(ORG, "java", 2);

        assertThat(response.hits()).filteredOn(hit -> "skill".equals(hit.type())).hasSize(2);
    }
}