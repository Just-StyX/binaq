package com.binaq.composition_layer.dtos;

import java.util.List;

public record QuizAnswerEntryDto(
        String questionId,
        String promptMarkdown,
        String questionType,
        List<String> selectedOptionIds,
        String openAnswerText,
        boolean isCorrect,
        double pointsAwarded
) {}
