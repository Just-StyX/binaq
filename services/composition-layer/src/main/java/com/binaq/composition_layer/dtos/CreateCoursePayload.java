package com.binaq.composition_layer.dtos;

public record CreateCoursePayload(
        String title,
        String description,
        boolean autoEnrollCreator,
        String billingType,       // "FREE", "ONE_TIME", "SUBSCRIPTION"
        String billingInterval,   // "", "MONTHLY", "QUARTERLY", "SEMI_ANNUAL", "YEARLY"
        Long priceCents,
        String currency
) {}
