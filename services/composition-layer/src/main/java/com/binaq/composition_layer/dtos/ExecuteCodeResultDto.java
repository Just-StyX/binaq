package com.binaq.composition_layer.dtos;

public record ExecuteCodeResultDto(
        String stdout,
        String stderr,
        int exitCode,
        long executionTimeMs,
        boolean timedOut
) {}
