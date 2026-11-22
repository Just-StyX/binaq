package com.binaq.composition_layer.dtos;

import java.util.List;

public record ScheduleTaskPayload(
        String courseId,
        String taskType,
        String title,
        String message,
        String actionUrl,
        List<String> recipientEmails,
        List<String> recipientUserIds,
        String runAtIso,
        int recurrenceIntervalSeconds
) {}
