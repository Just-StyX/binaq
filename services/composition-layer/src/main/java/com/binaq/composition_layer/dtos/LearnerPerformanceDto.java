package com.binaq.composition_layer.dtos;

import java.util.List;

public record LearnerPerformanceDto(
        int totalEnrolledCourses,
        int completedCourses,
        double overallCompletionPct,
        Double overallQuizAverage,
        int totalWatchTimeSeconds,
        int totalQuizzesTaken,
        List<CoursePerformanceItemDto> courses
) {}
