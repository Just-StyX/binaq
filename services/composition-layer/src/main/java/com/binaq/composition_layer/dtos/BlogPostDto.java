package com.binaq.composition_layer.dtos;

import java.util.List;

public record BlogPostDto(
        String id,
        String slug,
        String title,
        String summary,
        String contentMarkdown,
        String coverImageUrl,
        String videoMediaId,
        String videoUrl,
        List<AttachmentDto> attachments,
        List<String> tags,
        String authorId,
        String authorName,
        boolean isPublished,
        int readingTimeMinutes,
        String publishedAt,
        String updatedAt
) {}
