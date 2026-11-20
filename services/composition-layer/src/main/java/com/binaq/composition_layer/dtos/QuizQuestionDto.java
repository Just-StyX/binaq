package com.binaq.composition_layer.dtos;

import java.util.List;

public record QuizQuestionDto(
        String id,
        String promptMarkdown,
        String questionType, // SINGLE_CHOICE, MULTI_CHOICE, OPEN_ENDED
        String imageUrl,
        String mediaId,
        List<QuizOptionDto> options,
        String expectedAnswer
) {}
