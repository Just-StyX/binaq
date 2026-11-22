package com.binaq.composition_layer.dtos;

public record CreateOfficeHourSlotPayload(
        String startsAtIso,
        String endsAtIso,
        String notes
) {}
