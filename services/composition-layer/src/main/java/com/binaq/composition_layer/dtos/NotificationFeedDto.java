package com.binaq.composition_layer.dtos;

import java.util.List;

public record NotificationFeedDto(
        List<NotificationDto> notifications,
        int unreadCount
) {}
