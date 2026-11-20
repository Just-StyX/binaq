package com.binaq.composition_layer.dtos;

public record LessonCommentDto(
        String id,
        String lessonId,
        String parentId,
        String userId,
        String authorName,
        String authorRole,
        String body,
        boolean isResolved,
        String createdAt
) {}
