package com.binaq.composition_layer;

import com.binaq.composition_layer.dtos.DashboardPayload;
import com.binaq.composition_layer.inner_service.DashboardAggregatorService;
import com.binaq.proto.lms.v1.EnrollmentSummary;
import com.binaq.proto.lms.v1.ListEnrollmentsRequest;
import com.binaq.proto.lms.v1.ListEnrollmentsResponse;
import com.binaq.proto.lms.v1.LmsCoreServiceGrpc;
import com.binaq.proto.lxp.v1.*;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.SyncTaskExecutor;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DashboardAggregatorServiceTest {

    @Mock
    private LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub;

    @Mock
    private LxpOverlayServiceGrpc.LxpOverlayServiceBlockingStub lxpStub;

    private DashboardAggregatorService dashboardService;

    @BeforeEach
    void setUp() {
        // Stub withDeadlineAfter to return the same mock stub instance
        when(lmsStub.withDeadlineAfter(anyLong(), any(TimeUnit.class))).thenReturn(lmsStub);
        when(lxpStub.withDeadlineAfter(anyLong(), any(TimeUnit.class))).thenReturn(lxpStub);

        // Use SyncTaskExecutor for deterministic, non-flaky unit testing
        dashboardService = new DashboardAggregatorService(lmsStub, lxpStub, new SyncTaskExecutor());
    }

    @Test
    void getLearnerDashboard_combinesLmsEnrollmentsAndLxpFeedWithContextAndPagination() throws Exception {
        EnrollmentSummary enrollment = EnrollmentSummary.newBuilder()
                .setCourseId("course-1")
                .setCourseTitle("Distributed Systems")
                .setCompletionPercentage(60.0)
                .build();

        ListEnrollmentsResponse lmsResp = ListEnrollmentsResponse.newBuilder()
                .addEnrollments(enrollment)
                .build();

        LearningItem feedItem = LearningItem.newBuilder()
                .setMediaId("media-77")
                .setTitle("Consensus Algorithms Explained")
                .setRelevanceScore(0.94f)
                .build();

        FeedResponse lxpResp = FeedResponse.newBuilder()
                .addItems(feedItem)
                .build();

        when(lmsStub.listUserEnrollments(any(ListEnrollmentsRequest.class))).thenReturn(lmsResp);
        when(lxpStub.getPersonalizedFeed(any(FeedRequest.class))).thenReturn(lxpResp);

        DashboardPayload payload = dashboardService
                .getLearnerDashboard("tenant-1", "user-1", List.of("STUDENT", "INSTRUCTOR"), 1, 10)
                .get(2, TimeUnit.SECONDS);

        assertThat(payload).isNotNull();
        assertThat(payload.mandatoryCourses().getEnrollmentsList()).hasSize(1);
        assertThat(payload.mandatoryCourses().getEnrollmentsList().getFirst().getCourseTitle())
                .isEqualTo("Distributed Systems");
        assertThat(payload.recommendedDiscovery().getItemsList()).hasSize(1);
        assertThat(payload.recommendedDiscovery().getItemsList().getFirst().getTitle())
                .isEqualTo("Consensus Algorithms Explained");

        // Verify RequestContext and Pagination propagation
        ArgumentCaptor<ListEnrollmentsRequest> lmsReqCaptor = ArgumentCaptor.forClass(ListEnrollmentsRequest.class);
        verify(lmsStub).listUserEnrollments(lmsReqCaptor.capture());
        assertThat(lmsReqCaptor.getValue().getCtx().getTenantId()).isEqualTo("tenant-1");
        assertThat(lmsReqCaptor.getValue().getCtx().getUserId()).isEqualTo("user-1");
        assertThat(lmsReqCaptor.getValue().getCtx().getRolesList()).containsExactly("STUDENT", "INSTRUCTOR");
        assertThat(lmsReqCaptor.getValue().getPagination().getPage()).isEqualTo(1);
        assertThat(lmsReqCaptor.getValue().getPagination().getPageSize()).isEqualTo(10);
    }

    @Test
    void getLearnerDashboard_gracefullyDegradesWhenLxpOverlayFails() throws Exception {
        EnrollmentSummary enrollment = EnrollmentSummary.newBuilder()
                .setCourseId("course-2")
                .setCourseTitle("Cloud Architecture")
                .setCompletionPercentage(100.0)
                .build();

        when(lmsStub.listUserEnrollments(any(ListEnrollmentsRequest.class)))
                .thenReturn(ListEnrollmentsResponse.newBuilder().addEnrollments(enrollment).build());
        when(lxpStub.getPersonalizedFeed(any(FeedRequest.class)))
                .thenThrow(new StatusRuntimeException(Status.DEADLINE_EXCEEDED));

        DashboardPayload payload = dashboardService
                .getLearnerDashboard("tenant-1", "user-1", List.of("STUDENT"), 0, 20)
                .get(2, TimeUnit.SECONDS);

        assertThat(payload).isNotNull();
        assertThat(payload.mandatoryCourses().getEnrollmentsList()).hasSize(1);
        assertThat(payload.recommendedDiscovery().getItemsList()).isEmpty();
    }
}

