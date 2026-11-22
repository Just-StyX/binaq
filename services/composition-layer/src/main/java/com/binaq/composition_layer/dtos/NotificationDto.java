package com.binaq.composition_layer.dtos;

public record NotificationDto(
        String id,
        String eventType,
        String title,
        String message,
        String actionUrl,
        boolean isRead,
        String createdAt
) {}
