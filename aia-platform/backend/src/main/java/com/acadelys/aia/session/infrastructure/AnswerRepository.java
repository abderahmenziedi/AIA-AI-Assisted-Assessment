package com.acadelys.aia.session.infrastructure;

import com.acadelys.aia.session.domain.Answer;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Current answers — one row per (step, question), upserted by autosave. */
public interface AnswerRepository extends JpaRepository<Answer, Long> {

    Optional<Answer> findBySessionStepIdAndQuestionId(Long sessionStepId, Long questionId);

    List<Answer> findBySessionStepId(Long sessionStepId);

    List<Answer> findBySessionStepIdIn(Collection<Long> sessionStepIds);
}
