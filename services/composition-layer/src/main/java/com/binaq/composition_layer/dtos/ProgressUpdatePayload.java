package com.binaq.composition_layer.dtos;

public record ProgressUpdatePayload(boolean completed, Double quizScore, Integer watchTimeSeconds) {}
