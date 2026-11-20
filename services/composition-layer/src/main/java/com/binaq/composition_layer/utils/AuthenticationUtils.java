package com.binaq.composition_layer.utils;

import com.binaq.composition_layer.dtos.TenantIdUserIdRoles;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class AuthenticationUtils {
    public static TenantIdUserIdRoles tenantIdUserIdRoles(Jwt jwt) {
        List<String> roles = new ArrayList<>();
        String tenantId = jwt.getClaimAsString("tenant_id");
        String userId = jwt.getSubject();
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess != null && realmAccess.get("roles") instanceof List<?> list) {
            roles = list.stream().map(Object::toString).toList();
        }
        return new TenantIdUserIdRoles(tenantId, userId, roles);
    }
}
