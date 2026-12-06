package com.acadelys.aia.job.domain;

/**
 * Step types of the interview flow (architecture doc §11.2). Each type
 * describes what will happen in a later phase — the assessment engines
 * themselves (question bank, code execution, live rooms) do not exist yet.
 */
public enum PipelineStepType {
    SCREENING,
    QCM,
    QROC,
    CODE,
    DEBUG,
    SYSTEM_DESIGN,
    LIVE_CODING,
    CULTURE_FIT
}
