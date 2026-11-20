package com.binaq.composition_layer.contracts;

import com.binaq.composition_layer.dtos.DashboardPayload;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public interface DashboardService {
    CompletableFuture<DashboardPayload> getLearnerDashboard(String tenantId, String userId, List<String> roles, int page, int size);
}
