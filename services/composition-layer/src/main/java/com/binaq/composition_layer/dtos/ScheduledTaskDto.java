package com.binaq.composition_layer.dtos;

public record ScheduledTaskDto(
        String id,
        String courseId,
        String taskType,
        String title,
        String message,
        String actionUrl,
        String runAt,
        int recurrenceIntervalSeconds,
        String status
) {}
