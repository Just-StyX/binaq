package com.binaq.composition_layer.dtos;

import java.util.List;

public record ModuleDto(
        String id,
        String title,
        int orderIndex,
        List<LessonDto> lessons
) {}
