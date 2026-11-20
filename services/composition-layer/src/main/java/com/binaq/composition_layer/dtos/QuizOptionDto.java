package com.binaq.composition_layer.dtos;

public record QuizOptionDto(
        String id,
        String text,
        String imageUrl,
        boolean isCorrect
) {}
