package com.binaq.composition_layer.dtos;

import java.util.List;

public record StudentGradebookRowDto(
        String userId,
        String status,
        double completionPct,
        int completedLessons,
        int totalLessons,
        Double averageQuizScore,
        int totalWatchTimeSeconds,
        String enrolledAt,
        String completedAt,
        List<LessonGradeDto> lessonGrades
) {}
