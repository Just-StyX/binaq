package com.binaq.composition_layer.dtos;

import java.util.List;

public record CourseDetailDto(
        String id,
        String title,
        String description,
        String instructorId,
        List<ModuleDto> modules,
        String billingType,
        String billingInterval,
        long priceCents,
        String currency,
        boolean hasActiveAccess,
        String accessExpiresAt
) {}
