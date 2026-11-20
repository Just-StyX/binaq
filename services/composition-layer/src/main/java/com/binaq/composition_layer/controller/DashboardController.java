package com.binaq.composition_layer.controller;

import com.binaq.composition_layer.contracts.DashboardService;
import com.binaq.composition_layer.dtos.DashboardResponse;
import com.binaq.composition_layer.dtos.TenantIdUserIdRoles;
import com.binaq.composition_layer.utils.CompositeLayerUtils;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/v1")
public class DashboardController {

    private final DashboardService aggregatorService;

    public DashboardController(DashboardService aggregatorService) {
        this.aggregatorService = aggregatorService;
    }

    @GetMapping("/dashboard")
    public Mono<DashboardResponse> getDashboard(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false, defaultValue = "10") int size
    ) {
        TenantIdUserIdRoles tur = CompositeLayerUtils.tenantIdUserIdRoles(jwt);

        return Mono.fromFuture(() ->
                aggregatorService.getLearnerDashboard(tur.tenantId(), tur.userId(), tur.roles(), page, size)
        ).map(DashboardResponse::fromPayload);
    }
}
