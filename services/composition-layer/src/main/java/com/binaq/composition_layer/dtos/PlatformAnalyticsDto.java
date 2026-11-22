package com.binaq.composition_layer.dtos;

import java.util.List;

public record PlatformAnalyticsDto(
        int totalActiveLearners,
        int totalLessonsCompleted,
        int totalQuizzesSubmitted,
        double averageQuizScore,
        int totalWatchMinutes,
        List<DailyMetricDto> dailySeries,
        List<CourseEngagementDto> topCourses
) {}
