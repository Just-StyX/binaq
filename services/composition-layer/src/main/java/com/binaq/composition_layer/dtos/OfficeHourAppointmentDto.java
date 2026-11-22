package com.binaq.composition_layer.dtos;

public record OfficeHourAppointmentDto(
        String id,
        String slotId,
        String studentId,
        String studentName,
        String studentEmail,
        String agenda,
        String roomId,
        String status,
        String bookedAt
) {}
