package com.binaq.composition_layer.dtos;

import java.util.List;

public record AddLessonPayload(
        String moduleTitle,
        String title,
        String contentType,
        String contentMarkdown,
        String mediaId,
        List<AttachmentDto> attachments,
        List<QuizQuestionDto> quizQuestions
) {}
