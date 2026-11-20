package com.binaq.composition_layer.dtos;

import java.util.List;

public record CourseGradebookDto(
        String courseId,
        String courseTitle,
        int totalEnrolled,
        double averageCompletionPct,
        Double averageQuizScore,
        List<StudentGradebookRowDto> students
) {}
