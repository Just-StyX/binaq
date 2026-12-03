package com.binaq.composition_layer.config;

import com.binaq.proto.analytics.v1.AnalyticsNotificationServiceGrpc;
import com.binaq.proto.lms.v1.LmsCoreServiceGrpc;
import com.binaq.proto.lxp.v1.LxpOverlayServiceGrpc;
import com.binaq.proto.media.v1.MediaServiceGrpc;
import com.binaq.proto.playground.v1.CodeRunnerServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GrpcClientConfig {

    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel lmsCoreChannel(
            @Value("${LMS_CORE_GRPC_TARGET:localhost:50051}") String target) {
        return ManagedChannelBuilder.forTarget(stripStaticPrefix(target))
                .usePlaintext()
                .build();
    }

    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel lxpOverlayChannel(
            @Value("${LXP_OVERLAY_GRPC_TARGET:localhost:50052}") String target) {
        return ManagedChannelBuilder.forTarget(stripStaticPrefix(target))
                .usePlaintext()
                .build();
    }

    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel mediaServerChannel(
            @Value("${MEDIA_SERVER_GRPC_TARGET:localhost:50053}") String target) {
        return ManagedChannelBuilder.forTarget(stripStaticPrefix(target))
                .usePlaintext()
                .build();
    }

    @Bean
    public ManagedChannel analyticsChannel(
            @Value("${ANALYTICS_SERVICE_HOST:analytics-notification}") String host,
            @Value("${ANALYTICS_SERVICE_PORT:50054}") int port) {
        return ManagedChannelBuilder.forAddress(host, port)
                .usePlaintext()
                .build();
    }

    @Bean(destroyMethod = "shutdownNow")
    public ManagedChannel codeRunnerChannel(
            @Value("${CODE_RUNNER_GRPC_TARGET:localhost:50055}") String target) {
        return ManagedChannelBuilder.forTarget(stripStaticPrefix(target))
                .usePlaintext()
                .build();
    }

    @Bean
    public CodeRunnerServiceGrpc.CodeRunnerServiceBlockingStub codeRunnerStub(
            ManagedChannel codeRunnerChannel) {
        return CodeRunnerServiceGrpc.newBlockingStub(codeRunnerChannel);
    }

    @Bean
    public AnalyticsNotificationServiceGrpc.AnalyticsNotificationServiceBlockingStub analyticsBlockingStub(
            ManagedChannel analyticsChannel) {
        return AnalyticsNotificationServiceGrpc.newBlockingStub(analyticsChannel);
    }

    @Bean
    public AnalyticsNotificationServiceGrpc.AnalyticsNotificationServiceStub analyticsAsyncStub(
            ManagedChannel analyticsChannel) {
        return AnalyticsNotificationServiceGrpc.newStub(analyticsChannel);
    }

    @Bean
    public LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsCoreStub(ManagedChannel lmsCoreChannel) {
        return LmsCoreServiceGrpc.newBlockingStub(lmsCoreChannel);
    }

    @Bean
    public LxpOverlayServiceGrpc.LxpOverlayServiceBlockingStub lxpOverlayStub(ManagedChannel lxpOverlayChannel) {
        return LxpOverlayServiceGrpc.newBlockingStub(lxpOverlayChannel);
    }

    @Bean
    public MediaServiceGrpc.MediaServiceBlockingStub mediaStub(ManagedChannel mediaServerChannel) {
        return MediaServiceGrpc.newBlockingStub(mediaServerChannel);
    }

    private String stripStaticPrefix(String target) {
        return target.startsWith("static://") ? target.substring("static://".length()) : target;
    }
}
