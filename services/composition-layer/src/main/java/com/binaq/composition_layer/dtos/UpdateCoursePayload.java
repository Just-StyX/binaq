package com.binaq.composition_layer.dtos;

public record UpdateCoursePayload(
        String title,
        String description,
        String billingType,
        String billingInterval,
        Long priceCents,
        String currency
) {}
