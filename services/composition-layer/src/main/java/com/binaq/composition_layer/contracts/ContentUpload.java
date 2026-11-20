package com.binaq.composition_layer.contracts;

import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Mono;

import java.util.Map;

public interface ContentUpload {
    Mono<Map<String, String>> uploadLessonVideo(Jwt jwt, String title, String summary, String skillsCsv, FilePart filePart);
    Mono<Map<String, Object>> getPlaybackUrl(Jwt jwt, String mediaId);
}
