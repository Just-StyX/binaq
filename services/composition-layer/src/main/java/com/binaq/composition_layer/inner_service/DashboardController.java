package com.binaq.composition_layer.inner_service;

import com.binaq.composition_layer.dtos.DashboardResponse;
import com.binaq.composition_layer.dtos.TenantIdUserIdRoles;
import com.binaq.composition_layer.utils.AuthenticationUtils;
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

    private final DashboardAggregatorService aggregatorService;

    public DashboardController(DashboardAggregatorService aggregatorService) {
        this.aggregatorService = aggregatorService;
    }

    @GetMapping("/dashboard")
    public Mono<DashboardResponse> getDashboard(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(value = "page", required = false, defaultValue = "0") int page,
            @RequestParam(value = "size", required = false, defaultValue = "10") int size
    ) {
        TenantIdUserIdRoles tur = AuthenticationUtils.tenantIdUserIdRoles(jwt);

        return Mono.fromFuture(() ->
                aggregatorService.getLearnerDashboard(tur.tenantId(), tur.userId(), tur.roles(), page, size)
        ).map(DashboardResponse::fromPayload);
    }
}
