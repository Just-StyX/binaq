package com.binaq.composition_layer.dtos;

import java.util.List;

public record StudentGradebookRowDto(
        String userId,
        String studentName,
        String studentEmail,
        String status,
        double completionPct,
        int completedLessons,
        int totalLessons,
        Double averageQuizScore,
        int totalQuizAttempts,
        int totalWatchTimeSeconds,
        String enrolledAt,
        String completedAt,
        List<LessonGradeDto> lessonGrades
) {}
