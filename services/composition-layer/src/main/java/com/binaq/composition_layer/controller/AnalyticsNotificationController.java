package com.binaq.composition_layer.controller;

import com.binaq.composition_layer.dtos.*;
import com.binaq.composition_layer.utils.CompositeLayerUtils;
import com.binaq.proto.analytics.v1.*;
import com.binaq.proto.common.v1.RequestContext;
import io.grpc.stub.StreamObserver;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class AnalyticsNotificationController {
    private final AnalyticsNotificationServiceGrpc.AnalyticsNotificationServiceBlockingStub blockingStub;
    private final AnalyticsNotificationServiceGrpc.AnalyticsNotificationServiceStub asyncStub;

    public AnalyticsNotificationController(
            AnalyticsNotificationServiceGrpc.AnalyticsNotificationServiceBlockingStub blockingStub,
            AnalyticsNotificationServiceGrpc.AnalyticsNotificationServiceStub asyncStub) {
        this.blockingStub = blockingStub;
        this.asyncStub = asyncStub;
    }

    @GetMapping("/notifications")
    public Mono<ResponseEntity<NotificationFeedDto>> listNotifications(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "25") int limit) {

        RequestContext ctx = CompositeLayerUtils.buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = blockingStub.listNotifications(ListNotificationsRequest.newBuilder()
                    .setCtx(ctx)
                    .setLimit(limit)
                    .build());

            List<NotificationDto> items = resp.getNotificationsList().stream()
                    .map(this::toDto)
                    .toList();

            return ResponseEntity.ok(new NotificationFeedDto(items, resp.getUnreadCount()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PutMapping("/notifications/{notificationId}/read")
    public Mono<ResponseEntity<Map<String, Boolean>>> markRead(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String notificationId) {

        RequestContext ctx = CompositeLayerUtils.buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = blockingStub.markNotificationRead(MarkNotificationReadRequest.newBuilder()
                    .setCtx(ctx)
                    .setNotificationId(notificationId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PutMapping("/notifications/read-all")
    public Mono<ResponseEntity<Map<String, Boolean>>> markAllRead(@AuthenticationPrincipal Jwt jwt) {
        RequestContext ctx = CompositeLayerUtils.buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = blockingStub.markAllNotificationsRead(MarkAllNotificationsReadRequest.newBuilder()
                    .setCtx(ctx)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping(value = "/notifications/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<NotificationDto>> streamNotifications(@AuthenticationPrincipal Jwt jwt) {
        RequestContext ctx = CompositeLayerUtils.buildContext(jwt);

        Flux<ServerSentEvent<NotificationDto>> grpcStream = Flux.create(sink -> {
            asyncStub.streamNotifications(
                    StreamNotificationsRequest.newBuilder().setCtx(ctx).build(),
                    new StreamObserver<>() {
                        @Override
                        public void onNext(NotificationItem item) {
                            sink.next(ServerSentEvent.<NotificationDto>builder()
                                    .id(item.getId())
                                    .event("notification")
                                    .data(toDto(item))
                                    .build());
                        }

                        @Override
                        public void onError(Throwable t) {
                            sink.complete();
                        }

                        @Override
                        public void onCompleted() {
                            sink.complete();
                        }
                    });
        });

        // Keep SSE connection alive across reverse proxies with a 25s heartbeat
        Flux<ServerSentEvent<NotificationDto>> heartbeat = Flux.interval(Duration.ofSeconds(25))
                .map(seq -> ServerSentEvent.<NotificationDto>builder()
                        .comment("keepalive")
                        .build());

        return Flux.merge(grpcStream, heartbeat);
    }

    @GetMapping("/analytics/overview")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<PlatformAnalyticsDto>> getPlatformAnalytics(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "14") int days) {

        RequestContext ctx = CompositeLayerUtils.buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = blockingStub.getPlatformAnalytics(GetPlatformAnalyticsRequest.newBuilder()
                    .setCtx(ctx)
                    .setDays(days)
                    .build());

            List<DailyMetricDto> daily = resp.getDailySeriesList().stream()
                    .map(d -> new DailyMetricDto(
                            d.getDate(),
                            d.getActiveLearners(),
                            d.getLessonsCompleted(),
                            d.getQuizzesSubmitted(),
                            d.getWatchMinutes()))
                    .toList();

            List<CourseEngagementDto> courses = resp.getTopCoursesList().stream()
                    .map(c -> new CourseEngagementDto(
                            c.getCourseId(),
                            c.getTotalEvents(),
                            c.getCompletions(),
                            c.getAverageQuizScore(),
                            c.getTotalWatchMinutes()))
                    .toList();

            return ResponseEntity.ok(new PlatformAnalyticsDto(
                    resp.getTotalActiveLearners(),
                    resp.getTotalLessonsCompleted(),
                    resp.getTotalQuizzesSubmitted(),
                    resp.getAverageQuizScore(),
                    resp.getTotalWatchMinutes(),
                    daily,
                    courses));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PutMapping("/notifications/preferences")
    public Mono<ResponseEntity<Map<String, Boolean>>> updateNotificationPreferences(
            @AuthenticationPrincipal Jwt jwt,
            @RequestBody NotificationPreferencesPayload body) {

        RequestContext ctx = CompositeLayerUtils.buildContext(jwt);
        String email = jwt.getClaimAsString("email");
        final String resolvedEmail = (email != null && !email.isBlank()) ? email : "";

        return Mono.fromCallable(() -> {
            var resp = blockingStub.upsertNotificationPreferences(
                    UpsertNotificationPreferencesRequest.newBuilder()
                            .setCtx(ctx)
                            .setEmail(resolvedEmail)
                            .setEmailEnabled(body.emailEnabled())
                            .setWeeklyDigestEnabled(body.weeklyDigestEnabled())
                            .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/notifications/schedules")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<ScheduledTaskDto>> scheduleTask(
            @AuthenticationPrincipal Jwt jwt,
            @RequestBody ScheduleTaskPayload body) {

        RequestContext ctx = CompositeLayerUtils.buildContext(jwt);

        return Mono.fromCallable(() -> {
            var builder = ScheduleTaskRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(body.courseId() != null ? body.courseId() : "")
                    .setTaskType(body.taskType() != null ? body.taskType() : "LIVE_CLASS_REMINDER")
                    .setTitle(body.title() != null ? body.title() : "")
                    .setMessage(body.message() != null ? body.message() : "")
                    .setActionUrl(body.actionUrl() != null ? body.actionUrl() : "/dashboard")
                    .setRunAtIso(body.runAtIso() != null ? body.runAtIso() : "")
                    .setRecurrenceIntervalSeconds(body.recurrenceIntervalSeconds());

            if (body.recipientEmails() != null) {
                builder.addAllRecipientEmails(body.recipientEmails());
            }
            if (body.recipientUserIds() != null) {
                builder.addAllRecipientUserIds(body.recipientUserIds());
            }

            var item = blockingStub.scheduleTask(builder.build());
            return ResponseEntity.ok(toScheduledDto(item));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/notifications/schedules")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<List<ScheduledTaskDto>>> listScheduledTasks(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false, defaultValue = "") String courseId) {

        RequestContext ctx = CompositeLayerUtils.buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = blockingStub.listScheduledTasks(ListScheduledTasksRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .build());

            List<ScheduledTaskDto> list = resp.getTasksList().stream()
                    .map(this::toScheduledDto)
                    .toList();
            return ResponseEntity.ok(list);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @DeleteMapping("/notifications/schedules/{taskId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> cancelScheduledTask(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String taskId) {

        RequestContext ctx = CompositeLayerUtils.buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = blockingStub.cancelScheduledTask(CancelScheduledTaskRequest.newBuilder()
                    .setCtx(ctx)
                    .setTaskId(taskId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/public/contact")
    public Mono<ResponseEntity<Map<String, Boolean>>> submitContactInquiry(
            @RequestBody ContactInquiryPayload body) {

        return Mono.fromCallable(() -> {
            var resp = blockingStub.sendContactInquiry(SendContactInquiryRequest.newBuilder()
                    .setSenderName(body.name() != null ? body.name() : "")
                    .setSenderEmail(body.email() != null ? body.email() : "")
                    .setTopic(body.topic() != null ? body.topic() : "GENERAL")
                    .setMessage(body.message() != null ? body.message() : "")
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private ScheduledTaskDto toScheduledDto(ScheduledTaskItem item) {
        return new ScheduledTaskDto(
                item.getId(),
                item.getCourseId(),
                item.getTaskType(),
                item.getTitle(),
                item.getMessage(),
                item.getActionUrl(),
                item.getRunAt(),
                item.getRecurrenceIntervalSeconds(),
                item.getStatus());
    }

    private NotificationDto toDto(NotificationItem item) {
        return new NotificationDto(
                item.getId(),
                item.getEventType(),
                item.getTitle(),
                item.getMessage(),
                item.getActionUrl(),
                item.getIsRead(),
                item.getCreatedAt());
    }
}