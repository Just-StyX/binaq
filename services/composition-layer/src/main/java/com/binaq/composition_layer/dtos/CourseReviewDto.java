package com.binaq.composition_layer.dtos;

public record CourseReviewDto(
        String id,
        String courseId,
        String userId,
        String reviewerName,
        int rating,
        String comment,
        String updatedAt
) {}
