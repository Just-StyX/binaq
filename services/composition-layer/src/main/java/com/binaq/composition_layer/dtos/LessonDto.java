package com.binaq.composition_layer.dtos;

import java.util.List;

public record LessonDto(
        String id,
        String title,
        String contentType,
        String mediaId,
        int orderIndex,
        boolean isCompleted,
        String contentMarkdown,
        List<AttachmentDto> attachments,
        List<QuizQuestionDto> quizQuestions,
        Double quizScore
) {}
