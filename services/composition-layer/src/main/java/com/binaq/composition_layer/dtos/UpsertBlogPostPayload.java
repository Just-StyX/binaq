package com.binaq.composition_layer.dtos;

import java.util.List;

public record UpsertBlogPostPayload(
        String title,
        String slug,
        String summary,
        String contentMarkdown,
        String coverImageUrl,
        String videoMediaId,
        String videoUrl,
        List<AttachmentDto> attachments,
        List<String> tags,
        boolean isPublished
) {}
