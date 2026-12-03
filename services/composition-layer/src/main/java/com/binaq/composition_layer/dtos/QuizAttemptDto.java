package com.binaq.composition_layer.dtos;

import java.util.List;

public record QuizAttemptDto(
        String id,
        String courseId,
        String lessonId,
        String userId,
        String studentName,
        double scorePct,
        String status,
        List<QuizAnswerEntryDto> answers,
        String instructorFeedback,
        String submittedAt,
        String gradedAt
) {}
