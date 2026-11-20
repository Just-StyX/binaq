package com.binaq.composition_layer.dtos;

public record CoursePerformanceItemDto(
        String courseId,
        String courseTitle,
        String status,
        double completionPct,
        int completedLessons,
        int totalLessons,
        Double averageQuizScore,
        int watchTimeSeconds,
        String enrolledAt,
        String completedAt
) {}
