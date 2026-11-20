package com.binaq.composition_layer.dtos;

public record LessonGradeDto(
        String lessonId,
        String lessonTitle,
        String contentType,
        boolean isCompleted,
        Double quizScore,
        int watchTimeSeconds
) {}
