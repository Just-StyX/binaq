package com.binaq.composition_layer.dtos;

public record ExecuteCodePayload(
        String language,
        String sourceCode,
        String stdin
) {}
