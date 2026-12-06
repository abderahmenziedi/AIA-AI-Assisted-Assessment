package com.acadelys.aia.question.domain;

/**
 * Controlled assessment item types (architecture doc §11.2). Each type has
 * dedicated content validation (see QuestionContentValidator); none of them
 * executes anything yet — engines arrive in later phases.
 */
public enum QuestionType {
    QCM,
    QROC,
    CODE,
    DEBUG,
    SYSTEM_DESIGN
}
