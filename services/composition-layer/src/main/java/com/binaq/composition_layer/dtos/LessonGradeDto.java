package com.binaq.composition_layer.dtos;

import java.util.List;

public record LessonGradeDto(
        String lessonId,
        String lessonTitle,
        String contentType,
        boolean isCompleted,
        Double quizScore,
        int watchTimeSeconds,
        List<QuizAttemptDto> attempts
) {}
