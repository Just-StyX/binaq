package com.binaq.composition_layer.dtos;

import java.util.List;

public record DashboardResponse(
        List<EnrollmentDto> enrollmentDtoList,
        List<LearningItemDto> learningItemDtoList
) {
    public static DashboardResponse fromPayload(DashboardPayload payload) {
        List<EnrollmentDto> enrollments = payload.mandatoryCourses().getEnrollmentsList()
                .stream()
                .map(EnrollmentDto::fromProto)
                .toList();

        List<LearningItemDto> items = payload.recommendedDiscovery().getItemsList()
                .stream()
                .map(LearningItemDto::fromProto)
                .toList();

        return new DashboardResponse(enrollments, items);
    }
}
