package com.binaq.composition_layer.dtos;

import java.util.List;

public record SubmitQuizAttemptPayload(
        double scorePct,
        boolean hasOpenEnded,
        List<QuizAnswerEntryDto> answers
) {}
