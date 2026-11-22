package com.binaq.composition_layer.dtos;

public record DailyMetricDto(
        String date,
        int activeLearners,
        int lessonsCompleted,
        int quizzesSubmitted,
        int watchMinutes
) {}
