package com.binaq.composition_layer.controller;

import com.binaq.composition_layer.contracts.ContentUpload;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class ContentUploadController {
    private final ContentUpload contentUpload;
    public ContentUploadController(ContentUpload contentUpload) {
        this.contentUpload = contentUpload;
    }

    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    @PostMapping(value = "/content/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<Map<String, String>> uploadLessonVideo(@AuthenticationPrincipal Jwt jwt, @RequestPart("title") String title,
            @RequestPart("summary") String summary, @RequestPart(value = "skills", required = false) String skillsCsv,
            @RequestPart("file") FilePart filePart) {
            return contentUpload.uploadLessonVideo(jwt, title, summary, skillsCsv, filePart);
    }

    @GetMapping("/media/{mediaId}/playback")
    public Mono<Map<String, Object>> getPlaybackUrl(@AuthenticationPrincipal Jwt jwt, @PathVariable String mediaId) {
        return contentUpload.getPlaybackUrl(jwt, mediaId);
    }
}
