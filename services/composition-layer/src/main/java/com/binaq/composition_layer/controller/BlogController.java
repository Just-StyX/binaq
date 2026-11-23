package com.binaq.composition_layer.controller;

import com.binaq.composition_layer.dtos.AttachmentDto;
import com.binaq.composition_layer.dtos.BlogPostDto;
import com.binaq.composition_layer.dtos.UpsertBlogPostPayload;
import com.binaq.proto.common.v1.RequestContext;
import com.binaq.proto.lms.v1.*;
import com.binaq.proto.media.v1.MediaServiceGrpc;
import com.binaq.proto.media.v1.PlaybackRequest;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.binaq.composition_layer.utils.CompositeLayerUtils.*;

@RestController
@RequestMapping("/api/v1")
public class BlogController {

    private final LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub;
    private final MediaServiceGrpc.MediaServiceBlockingStub mediaStub;
    private final String mediaStorageRoot;

    public BlogController(
            LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub, MediaServiceGrpc.MediaServiceBlockingStub mediaStub,
            @Value("${MEDIA_STORAGE_ROOT:/app/storage/media}") String mediaStorageRoot) {
        this.lmsStub = lmsStub;
        this.mediaStub = mediaStub;
        this.mediaStorageRoot = mediaStorageRoot;
    }

    // -------------------------------------------------------------------------
    // Public Unauthenticated Blog Endpoints (/api/v1/public/blog/**)
    // -------------------------------------------------------------------------

    @GetMapping("/public/blog")
    public Mono<ResponseEntity<List<BlogPostDto>>> listPublicPosts(
            @RequestParam(required = false, defaultValue = "") String tag) {

        RequestContext ctx = buildContext(null);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.listBlogPosts(ListBlogPostsRequest.newBuilder()
                    .setCtx(ctx)
                    .setIncludeDrafts(false)
                    .setTagFilter(tag)
                    .build());

            List<BlogPostDto> posts = resp.getPostsList().stream()
                    .map(this::toDto)
                    .toList();

            return ResponseEntity.ok(posts);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/public/blog/{slug}")
    public Mono<ResponseEntity<BlogPostDto>> getPublicPostBySlug(@PathVariable String slug) {
        RequestContext ctx = buildContext(null);

        return Mono.fromCallable(() -> {
            try {
                var item = lmsStub.getBlogPostBySlug(GetBlogPostBySlugRequest.newBuilder()
                        .setCtx(ctx)
                        .setSlug(slug)
                        .build());

                if (!item.getIsPublished()) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Blog post not found");
                }
                return ResponseEntity.ok(toDto(item));
            } catch (StatusRuntimeException ex) {
                if (ex.getStatus().getCode() == Status.Code.NOT_FOUND) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Blog post not found");
                }
                throw ex;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/public/blog/media-playback/{mediaId}")
    public Mono<ResponseEntity<Map<String, String>>> getPublicBlogMediaPlayback(@PathVariable String mediaId) {
        RequestContext ctx = buildContext(null);

        return Mono.fromCallable(() -> {
            var resp = mediaStub.getPlaybackUrl(PlaybackRequest.newBuilder()
                    .setCtx(ctx)
                    .setMediaId(mediaId)
                    .build());

            String rawUrl = resp.getHlsManifestUrl();
            String publicUrl = rawUrl.replaceFirst("/stream/", "/api/v1/public/blog/stream/");

            return ResponseEntity.ok(Map.of(
                    "mediaId", mediaId,
                    "hlsManifestUrl", publicUrl,
                    "status", "200"
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/public/blog/media/{tenantId}/{filename}")
    public Mono<ResponseEntity<Resource>> servePublicBlogMedia(
            @PathVariable String tenantId,
            @PathVariable String filename) {
        return Mono.fromCallable(() -> {
            Path baseDir = Paths.get(mediaStorageRoot, "blog", tenantId).normalize().toAbsolutePath();
            Path filePath = baseDir.resolve(filename).normalize().toAbsolutePath();

            if (!filePath.startsWith(baseDir) || !Files.exists(filePath) || !Files.isRegularFile(filePath)) {
                return ResponseEntity.notFound().<Resource>build();
            }

            Resource resource = new FileSystemResource(filePath);
            MediaType contentType = MediaTypeFactory.getMediaType(resource)
                    .orElse(MediaType.APPLICATION_OCTET_STREAM);

            return ResponseEntity.ok()
                    .contentType(contentType)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + filename + "\"")
                    .body(resource);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    // -------------------------------------------------------------------------
    // Authenticated Instructor / Admin Blog Authoring Endpoints (/api/v1/blog/**)
    // -------------------------------------------------------------------------

    @GetMapping("/blog/manage")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<List<BlogPostDto>>> listAllPostsForAuthor(@AuthenticationPrincipal Jwt jwt) {
        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.listBlogPosts(ListBlogPostsRequest.newBuilder()
                    .setCtx(ctx)
                    .setIncludeDrafts(true)
                    .setTagFilter("")
                    .build());

            List<BlogPostDto> posts = resp.getPostsList().stream()
                    .map(this::toDto)
                    .toList();

            return ResponseEntity.ok(posts);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/blog")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<BlogPostDto>> createBlogPost(
            @AuthenticationPrincipal Jwt jwt,
            @RequestBody UpsertBlogPostPayload body) {

        RequestContext ctx = buildContext(jwt);
        String authorName = resolveAuthorName(jwt);

        return Mono.fromCallable(() -> {
            var reqBuilder = CreateBlogPostRequest.newBuilder()
                    .setCtx(ctx)
                    .setTitle(body.title() != null ? body.title() : "")
                    .setSlug(body.slug() != null ? body.slug() : "")
                    .setSummary(body.summary() != null ? body.summary() : "")
                    .setContentMarkdown(body.contentMarkdown() != null ? body.contentMarkdown() : "")
                    .setCoverImageUrl(body.coverImageUrl() != null ? body.coverImageUrl() : "")
                    .setVideoMediaId(body.videoMediaId() != null ? body.videoMediaId() : "")
                    .setVideoUrl(body.videoUrl() != null ? body.videoUrl() : "")
                    .setAuthorName(authorName)
                    .setIsPublished(body.isPublished());

            if (body.tags() != null) {
                reqBuilder.addAllTags(body.tags());
            }
            if (body.attachments() != null) {
                for (AttachmentDto att : body.attachments()) {
                    reqBuilder.addAttachments(AttachmentItem.newBuilder()
                            .setName(att.name() != null ? att.name() : "attachment")
                            .setFileType(att.fileType() != null ? att.fileType() : "OTHER")
                            .setUrl(att.url() != null ? att.url() : "")
                            .build());
                }
            }

            try {
                var created = lmsStub.createBlogPost(reqBuilder.build());
                return ResponseEntity.ok(toDto(created));
            } catch (StatusRuntimeException ex) {
                if (ex.getStatus().getCode() == Status.Code.ALREADY_EXISTS) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Slug already exists");
                }
                throw ex;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PutMapping("/blog/{postId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<BlogPostDto>> updateBlogPost(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String postId,
            @RequestBody UpsertBlogPostPayload body) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var reqBuilder = UpdateBlogPostRequest.newBuilder()
                    .setCtx(ctx)
                    .setPostId(postId)
                    .setTitle(body.title() != null ? body.title() : "")
                    .setSlug(body.slug() != null ? body.slug() : "")
                    .setSummary(body.summary() != null ? body.summary() : "")
                    .setContentMarkdown(body.contentMarkdown() != null ? body.contentMarkdown() : "")
                    .setCoverImageUrl(body.coverImageUrl() != null ? body.coverImageUrl() : "")
                    .setVideoMediaId(body.videoMediaId() != null ? body.videoMediaId() : "")
                    .setVideoUrl(body.videoUrl() != null ? body.videoUrl() : "")
                    .setIsPublished(body.isPublished());

            if (body.tags() != null) {
                reqBuilder.addAllTags(body.tags());
            }
            if (body.attachments() != null) {
                for (AttachmentDto att : body.attachments()) {
                    reqBuilder.addAttachments(AttachmentItem.newBuilder()
                            .setName(att.name() != null ? att.name() : "attachment")
                            .setFileType(att.fileType() != null ? att.fileType() : "OTHER")
                            .setUrl(att.url() != null ? att.url() : "")
                            .build());
                }
            }

            var updated = lmsStub.updateBlogPost(reqBuilder.build());
            return ResponseEntity.ok(toDto(updated));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @DeleteMapping("/blog/{postId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteBlogPost(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String postId) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.deleteBlogPost(DeleteEntityRequest.newBuilder()
                    .setCtx(ctx)
                    .setId(postId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping(value = "/blog/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<AttachmentDto>> uploadBlogMedia(
            @AuthenticationPrincipal Jwt jwt,
            @RequestPart("file") FilePart filePart) {

        String tenantId = resolveTenantId(jwt);
        String originalName = filePart.filename();
        String safeName = UUID.randomUUID() + "-" + originalName.replaceAll("[^a-zA-Z0-9._-]", "_");
        Path dirPath = Paths.get(mediaStorageRoot, "blog", tenantId);
        Path targetFile = dirPath.resolve(safeName);

        String fileType = detectFileType(originalName);
        String publicUrl = "/api/v1/public/blog/media/" + tenantId + "/" + safeName;

        return Mono.fromCallable(() -> Files.createDirectories(dirPath))
                .subscribeOn(Schedulers.boundedElastic())
                .then(filePart.transferTo(targetFile))
                .thenReturn(ResponseEntity.ok(new AttachmentDto(originalName, fileType, publicUrl)));
    }

    private BlogPostDto toDto(BlogPostItem item) {
        List<AttachmentDto> attachments = item.getAttachmentsList().stream()
                .map(a -> new AttachmentDto(a.getName(), a.getFileType(), a.getUrl()))
                .toList();

        return new BlogPostDto(
                item.getId(),
                item.getSlug(),
                item.getTitle(),
                item.getSummary(),
                item.getContentMarkdown(),
                item.getCoverImageUrl(),
                item.getVideoMediaId(),
                item.getVideoUrl(),
                attachments,
                item.getTagsList(),
                item.getAuthorId(),
                item.getAuthorName(),
                item.getIsPublished(),
                item.getReadingTimeMinutes(),
                item.getPublishedAt(),
                item.getUpdatedAt()
        );
    }

    private String resolveAuthorName(Jwt jwt) {
        if (jwt == null) return "Binaq Editorial";
        String name = jwt.getClaimAsString("name");
        if (name != null && !name.isBlank()) return name;
        String username = jwt.getClaimAsString("preferred_username");
        return (username != null && !username.isBlank()) ? username : "Binaq Editorial";
    }
}

