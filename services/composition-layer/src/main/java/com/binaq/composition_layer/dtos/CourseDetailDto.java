package com.binaq.composition_layer.dtos;

import java.util.List;

public record CourseDetailDto(
        String id,
        String title,
        String description,
        String instructorId,
        List<ModuleDto> modules
) {}
