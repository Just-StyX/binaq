package com.binaq.composition_layer.dtos;

import java.util.List;

public record UpdateLessonPayload(
        String title,
        String contentType,
        String contentMarkdown,
        String mediaId,
        List<AttachmentDto> attachments,
        List<QuizQuestionDto> quizQuestions
) {}
