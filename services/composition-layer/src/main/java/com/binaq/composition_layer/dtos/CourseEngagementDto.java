package com.binaq.composition_layer.dtos;

public record CourseEngagementDto(
        String courseId,
        int totalEvents,
        int completions,
        double averageQuizScore,
        int totalWatchMinutes
) {}
