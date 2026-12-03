package com.binaq.composition_layer.dtos;

import java.util.List;
public record CourseReviewsSummaryDto(
        double averageRating,
        int reviewCount,
        List<CourseReviewDto> reviews
) {}
