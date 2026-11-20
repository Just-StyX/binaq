package com.binaq.edge_gateway.config;

import java.util.List;

public record CurrentUserDto(
        String userId,
        String username,
        List<String> roles,
        boolean canAuthor,
        boolean isAuthenticated
) {}
