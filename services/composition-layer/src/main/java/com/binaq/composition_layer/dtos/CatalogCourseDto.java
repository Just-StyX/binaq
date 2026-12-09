package com.binaq.composition_layer.dtos;

public record CatalogCourseDto(
        String id,
        String title,
        String description,
        String instructorId,
        int moduleCount,
        int lessonCount,
        boolean isEnrolled,
        double completionPercentage,
        double averageRating,
        int reviewCount,
        String billingType,
        String billingInterval,
        long priceCents,
        String currency,
        String accessExpiresAt
) {}
