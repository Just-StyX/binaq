package com.binaq.composition_layer.dtos;

public record OfficeHourSlotDto(
        String id,
        String courseId,
        String instructorId,
        String instructorName,
        String startsAt,
        String endsAt,
        String notes,
        boolean isBooked,
        OfficeHourAppointmentDto appointment,
        long hourlyRateCents,
        long slotPriceCents,
        String currency
) {}
