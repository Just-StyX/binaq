package com.binaq.composition_layer.dtos;

import java.util.List;

public record GradeQuizAttemptPayload(
        double updatedScorePct,
        String instructorFeedback,
        List<QuizAnswerEntryDto> gradedAnswers
) {}
