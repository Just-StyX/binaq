package com.binaq.composition_layer.inner_service;

import com.binaq.composition_layer.contracts.ContentUpload;
import com.binaq.composition_layer.utils.CompositeLayerUtils;
import com.binaq.proto.common.v1.RequestContext;
import com.binaq.proto.media.v1.MediaServiceGrpc;
import com.binaq.proto.media.v1.PlaybackRequest;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ContentUploadService implements ContentUpload {
    private final RabbitTemplate rabbitTemplate;
    private final MediaServiceGrpc.MediaServiceBlockingStub mediaStub;

    public ContentUploadService(RabbitTemplate rabbitTemplate, MediaServiceGrpc.MediaServiceBlockingStub mediaStub) {
        this.rabbitTemplate = rabbitTemplate;
        this.mediaStub = mediaStub;
    }

    @Override
    public Mono<Map<String, String>> uploadLessonVideo(Jwt jwt, String title, String summary, String skillsCsv, FilePart filePart) {
        var ctx = CompositeLayerUtils.tenantIdUserIdRoles(jwt);
        String mediaId = UUID.randomUUID().toString();
        Path rawDir = Path.of("/app/storage/media/raw", ctx.tenantId());
        Path targetFile = rawDir.resolve(mediaId + ".mp4");

        return Mono.fromCallable(() -> Files.createDirectories(rawDir))
                .then(filePart.transferTo(targetFile))
                .doOnSuccess(ignored -> {
                    // 1. Trigger Go FFmpeg HLS Transcoder
                    rabbitTemplate.convertAndSend("binaq.events", "media.uploaded", Map.of(
                            "tenant_id", ctx.tenantId(),
                            "media_id", mediaId,
                            "raw_path", targetFile.toString()
                    ));

                    // 2. Trigger Rust LXP pgvector Indexing
                    List<String> skills = (skillsCsv == null || skillsCsv.isBlank())
                            ? List.of("General")
                            : List.of(skillsCsv.split("\\s*,\\s*"));

                    rabbitTemplate.convertAndSend("binaq.events", "content.created", Map.of(
                            "tenant_id", ctx.tenantId(),
                            "media_id", mediaId,
                            "title", title,
                            "summary", summary,
                            "skills", skills
                    ));
                })
                .thenReturn(Map.of(
                        "mediaId", mediaId,
                        "status", "TRANSCODING_QUEUED"
                ));
    }

    @Override
    public Mono<Map<String, Object>> getPlaybackUrl(Jwt jwt, String mediaId) {
        var ctx = CompositeLayerUtils.tenantIdUserIdRoles(jwt);
        return Mono.fromCallable(() -> {
            var resp = mediaStub.getPlaybackUrl(PlaybackRequest.newBuilder()
                    .setCtx(RequestContext.newBuilder()
                            .setTenantId(ctx.tenantId())
                            .setUserId(ctx.userId())
                            .build())
                    .setMediaId(mediaId)
                    .build());

            return Map.of(
                    "manifestUrl", resp.getHlsManifestUrl(),
                    "dashManifestUrl", resp.getDashManifestUrl(),
                    "expiresAtUnix", resp.getExpiresAtUnix(),
                    "durationSeconds", resp.getDurationSeconds(),
                    "title", "Lesson Stream"
            );
        });
    }
}
