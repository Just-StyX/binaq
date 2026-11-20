package com.binaq.composition_layer.dtos;

import java.util.List;

public record TenantIdUserIdRoles(
        String tenantId, String userId, List<String> roles
) {
}
