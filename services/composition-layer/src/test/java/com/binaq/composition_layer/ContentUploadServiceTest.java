package com.binaq.composition_layer;

import com.binaq.composition_layer.inner_service.ContentUploadService;
import com.binaq.proto.media.v1.MediaServiceGrpc;
import com.binaq.proto.media.v1.PlaybackRequest;
import com.binaq.proto.media.v1.PlaybackResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContentUploadServiceTest {

    @Mock
    private RabbitTemplate rabbitTemplate;

    @Mock
    private MediaServiceGrpc.MediaServiceBlockingStub mediaStub;

    @Mock
    private FilePart filePart;

    private ContentUploadService contentUploadService;

    @BeforeEach
    void setUp() {
        contentUploadService = new ContentUploadService(rabbitTemplate, mediaStub);
    }

    @Test
    @SuppressWarnings("unchecked")
    void uploadLessonVideo_savesFileAndPublishesTranscodeAndVectorIndexingEvents() {
        Jwt jwt = buildJwt("inst-101", "tenant-abc");
        when(filePart.transferTo(any(Path.class))).thenReturn(Mono.empty());

        try (MockedStatic<Files> filesMock = mockStatic(Files.class)) {
            filesMock.when(() -> Files.createDirectories(any(Path.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            StepVerifier.create(contentUploadService.uploadLessonVideo(
                            jwt,
                            "Async Rust Deep Dive",
                            "Tokio runtime & gRPC tuning",
                            "Rust, gRPC , Systems",
                            filePart))
                    .assertNext(result -> {
                        assertThat(result.get("mediaId")).isNotBlank();
                        assertThat(result.get("status")).isEqualTo("TRANSCODING_QUEUED");
                    })
                    .verifyComplete();

            // 1. Verify media.uploaded event for Go FFmpeg worker
            ArgumentCaptor<Map<String, Object>> uploadedCaptor = ArgumentCaptor.forClass(Map.class);
            verify(rabbitTemplate).convertAndSend(eq("binaq.events"), eq("media.uploaded"), uploadedCaptor.capture());
            Map<String, Object> uploadedPayload = uploadedCaptor.getValue();
            assertThat(uploadedPayload.get("tenant_id")).isEqualTo("tenant-abc");
            assertThat(uploadedPayload.get("media_id")).isNotNull();
            assertThat(uploadedPayload.get("raw_path").toString())
                    .startsWith("/app/storage/media/raw/tenant-abc/")
                    .endsWith(".mp4");

            // 2. Verify content.created event with trimmed skills list for Rust LXP pgvector indexer
            ArgumentCaptor<Map<String, Object>> createdCaptor = ArgumentCaptor.forClass(Map.class);
            verify(rabbitTemplate).convertAndSend(eq("binaq.events"), eq("content.created"), createdCaptor.capture());
            Map<String, Object> createdPayload = createdCaptor.getValue();
            assertThat(createdPayload.get("title")).isEqualTo("Async Rust Deep Dive");
            assertThat(createdPayload.get("summary")).isEqualTo("Tokio runtime & gRPC tuning");
            assertThat((List<String>) createdPayload.get("skills"))
                    .containsExactly("Rust", "gRPC", "Systems");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void uploadLessonVideo_defaultsSkillsToGeneralWhenBlank() {
        Jwt jwt = buildJwt("inst-101", "tenant-abc");
        when(filePart.transferTo(any(Path.class))).thenReturn(Mono.empty());

        try (MockedStatic<Files> filesMock = mockStatic(Files.class)) {
            filesMock.when(() -> Files.createDirectories(any(Path.class)))
                    .thenAnswer(inv -> inv.getArgument(0));

            StepVerifier.create(contentUploadService.uploadLessonVideo(
                            jwt,
                            "General Orientation",
                            "Welcome video",
                            "   ",
                            filePart))
                    .assertNext(result -> assertThat(result.get("status")).isEqualTo("TRANSCODING_QUEUED"))
                    .verifyComplete();

            ArgumentCaptor<Map<String, Object>> createdCaptor = ArgumentCaptor.forClass(Map.class);
            verify(rabbitTemplate).convertAndSend(eq("binaq.events"), eq("content.created"), createdCaptor.capture());
            assertThat((List<String>) createdCaptor.getValue().get("skills"))
                    .containsExactly("General");
        }
    }

    @Test
    void getPlaybackUrl_mapsGrpcResponseToManifestPayload() {
        Jwt jwt = buildJwt("student-555", "tenant-xyz");

        PlaybackResponse grpcResp = PlaybackResponse.newBuilder()
                .setHlsManifestUrl("http://localhost:8090/stream/tenant-xyz/media-1/master.m3u8?sig=abc")
                .setDashManifestUrl("http://localhost:8090/stream/tenant-xyz/media-1/manifest.mpd?sig=abc")
                .setExpiresAtUnix(1799999999L)
                .setDurationSeconds(1240)
                .build();

        when(mediaStub.getPlaybackUrl(any(PlaybackRequest.class))).thenReturn(grpcResp);

        StepVerifier.create(contentUploadService.getPlaybackUrl(jwt, "media-1"))
                .assertNext(payload -> {
                    assertThat(payload.get("manifestUrl"))
                            .isEqualTo("http://localhost:8090/stream/tenant-xyz/media-1/master.m3u8?sig=abc");
                    assertThat(payload.get("dashManifestUrl"))
                            .isEqualTo("http://localhost:8090/stream/tenant-xyz/media-1/manifest.mpd?sig=abc");
                    assertThat(payload.get("expiresAtUnix")).isEqualTo(1799999999L);
                    assertThat(payload.get("durationSeconds")).isEqualTo(1240);
                    assertThat(payload.get("title")).isEqualTo("Lesson Stream");
                })
                .verifyComplete();

        ArgumentCaptor<PlaybackRequest> reqCaptor = ArgumentCaptor.forClass(PlaybackRequest.class);
        verify(mediaStub).getPlaybackUrl(reqCaptor.capture());
        assertThat(reqCaptor.getValue().getCtx().getTenantId()).isEqualTo("tenant-xyz");
        assertThat(reqCaptor.getValue().getCtx().getUserId()).isEqualTo("student-555");
        assertThat(reqCaptor.getValue().getMediaId()).isEqualTo("media-1");
    }

    private Jwt buildJwt(String subject, String tenantId) {
        return new Jwt(
                "mock-token",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of("alg", "none"),
                Map.of(
                        "sub", subject,
                        "tenant_id", tenantId,
                        "realm_access", Map.of("roles", List.of("INSTRUCTOR"))
                )
        );
    }
}

