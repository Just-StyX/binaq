package com.binaq.composition_layer.dtos;

import com.binaq.proto.lms.v1.EnrollmentSummary;

public record EnrollmentDto(
        String courseId,
        String courseTitle,
        String status,
        String dueDateIso,
        double completionPercentage
) {
    public static EnrollmentDto fromProto(EnrollmentSummary proto) {
        return new EnrollmentDto(
                proto.getCourseId(),
                proto.getCourseTitle(),
                proto.getStatus(),
                proto.getDueDateIso(),
                proto.getCompletionPercentage()
        );
    }
}
