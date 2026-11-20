package com.binaq.composition_layer.inner_service;

import com.binaq.composition_layer.contracts.DashboardService;
import com.binaq.composition_layer.dtos.DashboardPayload;
import com.binaq.proto.common.v1.Pagination;
import com.binaq.proto.common.v1.RequestContext;
import com.binaq.proto.lms.v1.ListEnrollmentsRequest;
import com.binaq.proto.lms.v1.ListEnrollmentsResponse;
import com.binaq.proto.lms.v1.LmsCoreServiceGrpc;
import com.binaq.proto.lxp.v1.FeedRequest;
import com.binaq.proto.lxp.v1.FeedResponse;
import com.binaq.proto.lxp.v1.LxpOverlayServiceGrpc;
import io.grpc.StatusRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

@Service
public class DashboardAggregatorService implements DashboardService {

    private static final Logger log = LoggerFactory.getLogger(DashboardAggregatorService.class);

    private final LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub;
    private final LxpOverlayServiceGrpc.LxpOverlayServiceBlockingStub lxpStub;
    private final TaskExecutor taskExecutor;

    public DashboardAggregatorService(
            LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub,
            LxpOverlayServiceGrpc.LxpOverlayServiceBlockingStub lxpStub,
            @Qualifier("applicationTaskExecutor") TaskExecutor taskExecutor) {
        this.lmsStub = lmsStub;
        this.lxpStub = lxpStub;
        this.taskExecutor = taskExecutor;
    }

    @Override
    public CompletableFuture<DashboardPayload> getLearnerDashboard(String tenantId, String userId, List<String> roles, int page, int size) {
        RequestContext ctx = RequestContext.newBuilder()
                .setTenantId(tenantId)
                .setUserId(userId)
                .addAllRoles(roles)
                .build();

        Pagination pagination = Pagination.newBuilder()
                .setPage(page)
                .setPageSize(size)
                .build();

        CompletableFuture<ListEnrollmentsResponse> lmsFuture = CompletableFuture.supplyAsync(() ->
                lmsStub.withDeadlineAfter(2, TimeUnit.SECONDS)
                        .listUserEnrollments(
                                ListEnrollmentsRequest.newBuilder()
                                        .setCtx(ctx)
                                        .setPagination(pagination)
                                        .build()
                        ), taskExecutor
        );

        CompletableFuture<FeedResponse> lxpFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return lxpStub.withDeadlineAfter(800, TimeUnit.MILLISECONDS)
                        .getPersonalizedFeed(
                                FeedRequest.newBuilder()
                                        .setCtx(ctx)
                                        .setPagination(pagination)
                                        .build()
                        );
            } catch (StatusRuntimeException ex) {
                log.warn("LXP overlay unavailable (status={}), returning empty feed fallback", ex.getStatus().getCode());
                return FeedResponse.getDefaultInstance();
            }
        }, taskExecutor);

        return lmsFuture.thenCombine(lxpFuture, DashboardPayload::new);
    }
}
