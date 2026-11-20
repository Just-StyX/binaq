package com.binaq.composition_layer.inner_service;

import com.binaq.composition_layer.dtos.*;
import com.binaq.proto.common.v1.RequestContext;
import com.binaq.proto.lms.v1.*;
import org.openpdf.text.*;
import org.openpdf.text.pdf.PdfContentByte;
import org.openpdf.text.pdf.PdfWriter;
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
import org.springframework.http.ContentDisposition;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.awt.Color;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

@RestController
@RequestMapping("/api/v1/courses")
public class CourseController {

    private final LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub;
    private final String mediaStorageRoot;

    public CourseController(
            LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub,
            @Value("${MEDIA_STORAGE_ROOT:/app/storage/media}") String mediaStorageRoot) {
        this.lmsStub = lmsStub;
        this.mediaStorageRoot = mediaStorageRoot;
    }

    @GetMapping
    public Mono<ResponseEntity<List<CatalogCourseDto>>> listPublishedCourses(
            @AuthenticationPrincipal Jwt jwt) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.listPublishedCourses(ListPublishedCoursesRequest.newBuilder()
                    .setCtx(ctx)
                    .build());

            List<CatalogCourseDto> courses = resp.getCoursesList().stream()
                    .map(c -> new CatalogCourseDto(
                            c.getId(),
                            c.getTitle(),
                            c.getDescription(),
                            c.getInstructorId(),
                            c.getModuleCount(),
                            c.getLessonCount(),
                            c.getIsEnrolled(),
                            c.getCompletionPercentage()
                    ))
                    .toList();

            return ResponseEntity.ok(courses);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/{courseId}/enroll")
    public Mono<ResponseEntity<Map<String, String>>> enrollInCourse(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.enrollUser(EnrollUserRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .build());

            return ResponseEntity.ok(Map.of(
                    "enrollmentId", resp.getEnrollmentId(),
                    "status", resp.getStatus()
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/{courseId}/lessons/{lessonId}/progress")
    public Mono<ResponseEntity<ProgressUpdateResponse>> updateLessonProgress(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @PathVariable String lessonId,
            @RequestBody ProgressUpdatePayload body) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var builder = UpdateProgressRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .setLessonId(lessonId)
                    .setCompleted(body.completed());

            if (body.quizScore() != null) {
                builder.setQuizScore(body.quizScore());
            }

            if (body.watchTimeSeconds() != null && body.watchTimeSeconds() > 0) {
                builder.setWatchTimeSeconds(body.watchTimeSeconds());
            }

            var resp = lmsStub.updateLessonProgress(builder.build());
            return ResponseEntity.ok(new ProgressUpdateResponse(
                    resp.getSuccess(),
                    resp.getUpdatedCoursePercentage()
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/{courseId}/gradebook")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<CourseGradebookDto>> getCourseGradebook(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.getCourseGradebook(GetCourseGradebookRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .build());

            List<StudentGradebookRowDto> students = resp.getStudentsList().stream()
                    .map(s -> new StudentGradebookRowDto(
                            s.getUserId(),
                            s.getStatus(),
                            s.getCompletionPct(),
                            s.getCompletedLessons(),
                            s.getTotalLessons(),
                            s.hasAverageQuizScore() ? s.getAverageQuizScore() : null,
                            s.getTotalWatchTimeSeconds(),
                            s.getEnrolledAt(),
                            s.getCompletedAt(),
                            s.getLessonGradesList().stream()
                                    .map(lg -> new LessonGradeDto(
                                            lg.getLessonId(),
                                            lg.getLessonTitle(),
                                            lg.getContentType(),
                                            lg.getIsCompleted(),
                                            lg.hasQuizScore() ? lg.getQuizScore() : null,
                                            lg.getWatchTimeSeconds()
                                    ))
                                    .toList()
                    ))
                    .toList();

            return ResponseEntity.ok(new CourseGradebookDto(
                    resp.getCourseId(),
                    resp.getCourseTitle(),
                    resp.getTotalEnrolled(),
                    resp.getAverageCompletionPct(),
                    resp.hasAverageQuizScore() ? resp.getAverageQuizScore() : null,
                    students
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PutMapping("/{courseId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> updateCourse(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @RequestBody UpdateCoursePayload body) {

        RequestContext ctx = buildContext(jwt);
        return Mono.fromCallable(() -> {
            var resp = lmsStub.updateCourse(UpdateCourseRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .setTitle(body.title() != null ? body.title() : "")
                    .setDescription(body.description() != null ? body.description() : "")
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @DeleteMapping("/{courseId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteCourse(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId) {

        RequestContext ctx = buildContext(jwt);
        return Mono.fromCallable(() -> {
            var resp = lmsStub.deleteCourse(DeleteEntityRequest.newBuilder()
                    .setCtx(ctx)
                    .setId(courseId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PutMapping("/{courseId}/modules/{moduleId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> updateModule(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @PathVariable String moduleId,
            @RequestBody UpdateModulePayload body) {

        RequestContext ctx = buildContext(jwt);
        return Mono.fromCallable(() -> {
            var resp = lmsStub.updateModule(UpdateModuleRequest.newBuilder()
                    .setCtx(ctx)
                    .setModuleId(moduleId)
                    .setTitle(body.title() != null ? body.title() : "")
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @DeleteMapping("/{courseId}/modules/{moduleId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteModule(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @PathVariable String moduleId) {

        RequestContext ctx = buildContext(jwt);
        return Mono.fromCallable(() -> {
            var resp = lmsStub.deleteModule(DeleteEntityRequest.newBuilder()
                    .setCtx(ctx)
                    .setId(moduleId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @DeleteMapping("/{courseId}/lessons/{lessonId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteLesson(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @PathVariable String lessonId) {

        RequestContext ctx = buildContext(jwt);
        return Mono.fromCallable(() -> {
            var resp = lmsStub.deleteLesson(DeleteEntityRequest.newBuilder()
                    .setCtx(ctx)
                    .setId(lessonId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, String>>> createCourse(
            @AuthenticationPrincipal Jwt jwt,
            @RequestBody CreateCoursePayload body) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var grpcReq = CreateCourseRequest.newBuilder()
                    .setCtx(ctx)
                    .setTitle(body.title() != null ? body.title() : "")
                    .setDescription(body.description() != null ? body.description() : "")
                    .setAutoEnrollCreator(body.autoEnrollCreator())
                    .build();

            var resp = lmsStub.createCourse(grpcReq);
            return ResponseEntity.ok(Map.of(
                    "courseId", resp.getCourseId(),
                    "status", resp.getStatus()
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PutMapping("/{courseId}/lessons/{lessonId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> updateLesson(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @PathVariable String lessonId,
            @RequestBody UpdateLessonPayload body) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var reqBuilder = UpdateLessonRequest.newBuilder()
                    .setCtx(ctx)
                    .setLessonId(lessonId)
                    .setTitle(body.title() != null ? body.title() : "")
                    .setContentType(body.contentType() != null ? body.contentType() : "")
                    .setContentMarkdown(body.contentMarkdown() != null ? body.contentMarkdown() : "")
                    .setMediaId(body.mediaId() != null ? body.mediaId() : "");

            if (body.attachments() != null) {
                for (AttachmentDto att : body.attachments()) {
                    reqBuilder.addAttachments(AttachmentItem.newBuilder()
                            .setName(att.name() != null ? att.name() : "attachment")
                            .setFileType(att.fileType() != null ? att.fileType() : "OTHER")
                            .setUrl(att.url() != null ? att.url() : "")
                            .build());
                }
            }

            if (body.quizQuestions() != null) {
                for (QuizQuestionDto q : body.quizQuestions()) {
                    var qBuilder = QuizQuestion.newBuilder()
                            .setId(q.id() != null ? q.id() : UUID.randomUUID().toString())
                            .setPromptMarkdown(q.promptMarkdown() != null ? q.promptMarkdown() : "")
                            .setQuestionType(q.questionType() != null ? q.questionType() : "SINGLE_CHOICE")
                            .setImageUrl(q.imageUrl() != null ? q.imageUrl() : "")
                            .setMediaId(q.mediaId() != null ? q.mediaId() : "")
                            .setExpectedAnswer(q.expectedAnswer() != null ? q.expectedAnswer() : "");

                    if (q.options() != null) {
                        for (QuizOptionDto opt : q.options()) {
                            qBuilder.addOptions(QuizOption.newBuilder()
                                    .setId(opt.id() != null ? opt.id() : UUID.randomUUID().toString())
                                    .setText(opt.text() != null ? opt.text() : "")
                                    .setImageUrl(opt.imageUrl() != null ? opt.imageUrl() : "")
                                    .setIsCorrect(opt.isCorrect())
                                    .build());
                        }
                    }
                    reqBuilder.addQuizQuestions(qBuilder.build());
                }
            }

            var resp = lmsStub.updateLesson(reqBuilder.build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/me/performance")
    public Mono<ResponseEntity<LearnerPerformanceDto>> getMyPerformance(
            @AuthenticationPrincipal Jwt jwt) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.getLearnerPerformance(GetLearnerPerformanceRequest.newBuilder()
                    .setCtx(ctx)
                    .build());

            List<CoursePerformanceItemDto> courses = resp.getCoursesList().stream()
                    .map(c -> new CoursePerformanceItemDto(
                            c.getCourseId(),
                            c.getCourseTitle(),
                            c.getStatus(),
                            c.getCompletionPct(),
                            c.getCompletedLessons(),
                            c.getTotalLessons(),
                            c.hasAverageQuizScore() ? c.getAverageQuizScore() : null,
                            c.getWatchTimeSeconds(),
                            c.getEnrolledAt(),
                            c.getCompletedAt()
                    ))
                    .toList();

            return ResponseEntity.ok(new LearnerPerformanceDto(
                    resp.getTotalEnrolledCourses(),
                    resp.getCompletedCourses(),
                    resp.getOverallCompletionPct(),
                    resp.hasOverallQuizAverage() ? resp.getOverallQuizAverage() : null,
                    resp.getTotalWatchTimeSeconds(),
                    resp.getTotalQuizzesTaken(),
                    courses
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/{courseId}")
    public Mono<ResponseEntity<CourseDetailDto>> getCourseDetails(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.getCourseDetails(GetCourseRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .build());

            List<ModuleDto> modules = resp.getModulesList().stream()
                    .map(m -> new ModuleDto(
                            m.getId(),
                            m.getTitle(),
                            m.getOrderIndex(),
                            m.getLessonsList().stream()
                                    .map(l -> new LessonDto(
                                            l.getId(),
                                            l.getTitle(),
                                            l.getContentType(),
                                            l.getMediaId(),
                                            l.getOrderIndex(),
                                            l.getIsCompleted(),
                                            l.getContentMarkdown(),
                                            l.getAttachmentsList().stream()
                                                    .map(a -> new AttachmentDto(a.getName(), a.getFileType(), a.getUrl()))
                                                    .toList(),
                                            l.getQuizQuestionsList().stream()
                                                    .map(q -> new QuizQuestionDto(
                                                            q.getId(),
                                                            q.getPromptMarkdown(),
                                                            q.getQuestionType(),
                                                            q.getImageUrl(),
                                                            q.getMediaId(),
                                                            q.getOptionsList().stream()
                                                                    .map(o -> new QuizOptionDto(
                                                                            o.getId(),
                                                                            o.getText(),
                                                                            o.getImageUrl(),
                                                                            o.getIsCorrect()
                                                                    ))
                                                                    .toList(),
                                                            q.getExpectedAnswer()
                                                    ))
                                                    .toList(),
                                            l.hasQuizScore() ? l.getQuizScore() : null
                                    ))
                                    .toList()
                    ))
                    .toList();


            return ResponseEntity.ok(new CourseDetailDto(
                    resp.getId(),
                    resp.getTitle(),
                    resp.getDescription(),
                    resp.getInstructorId(),
                    modules
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/{courseId}/lessons")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, String>>> addLesson(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @RequestBody AddLessonPayload body) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var reqBuilder = AddLessonRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .setModuleTitle(body.moduleTitle() != null ? body.moduleTitle() : "")
                    .setTitle(body.title() != null ? body.title() : "")
                    .setContentType(body.contentType() != null ? body.contentType() : "")
                    .setContentMarkdown(body.contentMarkdown() != null ? body.contentMarkdown() : "")
                    .setMediaId(body.mediaId() != null ? body.mediaId() : "");

            if (body.attachments() != null) {
                for (AttachmentDto att : body.attachments()) {
                    reqBuilder.addAttachments(AttachmentItem.newBuilder()
                            .setName(att.name() != null ? att.name() : "attachment")
                            .setFileType(att.fileType() != null ? att.fileType() : "OTHER")
                            .setUrl(att.url() != null ? att.url() : "")
                            .build());
                }
            }

            if (body.quizQuestions() != null) {
                for (QuizQuestionDto q : body.quizQuestions()) {
                    var qBuilder = QuizQuestion.newBuilder()
                            .setId(q.id() != null ? q.id() : UUID.randomUUID().toString())
                            .setPromptMarkdown(q.promptMarkdown() != null ? q.promptMarkdown() : "")
                            .setQuestionType(q.questionType() != null ? q.questionType() : "SINGLE_CHOICE")
                            .setImageUrl(q.imageUrl() != null ? q.imageUrl() : "")
                            .setMediaId(q.mediaId() != null ? q.mediaId() : "")
                            .setExpectedAnswer(q.expectedAnswer() != null ? q.expectedAnswer() : "");

                    if (q.options() != null) {
                        for (QuizOptionDto opt : q.options()) {
                            qBuilder.addOptions(QuizOption.newBuilder()
                                    .setId(opt.id() != null ? opt.id() : UUID.randomUUID().toString())
                                    .setText(opt.text() != null ? opt.text() : "")
                                    .setImageUrl(opt.imageUrl() != null ? opt.imageUrl() : "")
                                    .setIsCorrect(opt.isCorrect())
                                    .build());
                        }
                    }
                    reqBuilder.addQuizQuestions(qBuilder.build());
                }
            }

            var resp = lmsStub.addLesson(reqBuilder.build());

            return ResponseEntity.ok(Map.of(
                    "moduleId", resp.getModuleId(),
                    "lessonId", resp.getLessonId()
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping(value = "/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<AttachmentDto>> uploadAttachment(
            @AuthenticationPrincipal Jwt jwt,
            @RequestPart("file") FilePart filePart) {

        String tenantId = resolveTenantId(jwt);
        String originalName = filePart.filename();
        String safeName = UUID.randomUUID() + "-" + originalName.replaceAll("[^a-zA-Z0-9._-]", "_");
        Path dirPath = Paths.get(mediaStorageRoot, "attachments", tenantId);
        Path targetFile = dirPath.resolve(safeName);

        String fileType = detectFileType(originalName);
        String publicUrl = "/api/v1/courses/attachments/" + tenantId + "/" + safeName;

        return Mono.fromCallable(() -> Files.createDirectories(dirPath))
                .subscribeOn(Schedulers.boundedElastic())
                .then(filePart.transferTo(targetFile))
                .thenReturn(ResponseEntity.ok(new AttachmentDto(originalName, fileType, publicUrl)));
    }

    @GetMapping("/attachments/{tenantId}/{filename}")
    public Mono<ResponseEntity<Resource>> getAttachment(
            @PathVariable String tenantId,
            @PathVariable String filename) {

        return Mono.fromCallable(() -> {
            Path baseDir = Paths.get(mediaStorageRoot, "attachments", tenantId).normalize().toAbsolutePath();
            Path filePath = baseDir.resolve(filename).normalize().toAbsolutePath();

            // Prevent path traversal outside the tenant's attachments directory
            if (!filePath.startsWith(baseDir) || !Files.exists(filePath) || !Files.isRegularFile(filePath)) {
                return ResponseEntity.notFound().<Resource>build();
            }

            Resource resource = new FileSystemResource(filePath);
            MediaType contentType = MediaTypeFactory.getMediaType(resource)
                    .orElse(MediaType.APPLICATION_OCTET_STREAM);

            // Strip the leading UUID prefix ("<uuid>-originalName.pdf") for a clean download filename
            String cleanName = filename.length() > 37 && filename.charAt(36) == '-'
                    ? filename.substring(37)
                    : filename;

            // Render PDFs and images inline in the browser; download code archives/source files as attachments
            ContentDisposition disposition = (contentType.equals(MediaType.APPLICATION_PDF)
                    || "image".equalsIgnoreCase(contentType.getType()))
                    ? ContentDisposition.inline().filename(cleanName).build()
                    : ContentDisposition.attachment().filename(cleanName).build();

            return ResponseEntity.ok()
                    .contentType(contentType)
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                    .body(resource);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/{courseId}/lessons/{lessonId}/comments")
    public Mono<ResponseEntity<List<LessonCommentDto>>> listLessonComments(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @PathVariable String lessonId) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.listLessonComments(ListLessonCommentsRequest.newBuilder()
                    .setCtx(ctx)
                    .setLessonId(lessonId)
                    .build());

            List<LessonCommentDto> list = resp.getCommentsList().stream()
                    .map(c -> new LessonCommentDto(
                            c.getId(),
                            c.getLessonId(),
                            c.getParentId(),
                            c.getUserId(),
                            c.getAuthorName(),
                            c.getAuthorRole(),
                            c.getBody(),
                            c.getIsResolved(),
                            c.getCreatedAt()
                    ))
                    .toList();
            return ResponseEntity.ok(list);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PostMapping("/{courseId}/lessons/{lessonId}/comments")
    public Mono<ResponseEntity<LessonCommentDto>> createLessonComment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @PathVariable String lessonId,
            @RequestBody CreateCommentPayload body) {

        RequestContext ctx = buildContext(jwt);
        String username = jwt.getClaimAsString("preferred_username");
        if (username == null || username.isBlank()) {
            username = jwt.getSubject();
        }

        boolean isInstructor = false;
        Object realmAccessObj = jwt.getClaim("realm_access");
        if (realmAccessObj instanceof Map<?, ?> realmAccess && realmAccess.get("roles") instanceof List<?> roles) {
            isInstructor = roles.stream()
                    .map(Object::toString)
                    .anyMatch(r -> "INSTRUCTOR".equalsIgnoreCase(r) || "ADMIN".equalsIgnoreCase(r) || "ADMINISTRATION".equalsIgnoreCase(r));
        }

        final String authorName = username;
        final String authorRole = isInstructor ? "INSTRUCTOR" : "STUDENT";

        return Mono.fromCallable(() -> {
            var c = lmsStub.createLessonComment(CreateLessonCommentRequest.newBuilder()
                    .setCtx(ctx)
                    .setLessonId(lessonId)
                    .setParentId(body.parentId() != null ? body.parentId() : "")
                    .setAuthorName(authorName)
                    .setAuthorRole(authorRole)
                    .setBody(body.body() != null ? body.body() : "")
                    .build());

            return ResponseEntity.ok(new LessonCommentDto(
                    c.getId(),
                    c.getLessonId(),
                    c.getParentId(),
                    c.getUserId(),
                    c.getAuthorName(),
                    c.getAuthorRole(),
                    c.getBody(),
                    c.getIsResolved(),
                    c.getCreatedAt()
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @PutMapping("/{courseId}/lessons/{lessonId}/comments/{commentId}/resolve")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> toggleCommentResolved(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @PathVariable String lessonId,
            @PathVariable String commentId,
            @RequestBody ResolveCommentPayload body) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.toggleCommentResolved(ToggleCommentResolvedRequest.newBuilder()
                    .setCtx(ctx)
                    .setCommentId(commentId)
                    .setIsResolved(body.isResolved())
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @DeleteMapping("/{courseId}/lessons/{lessonId}/comments/{commentId}")
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteLessonComment(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId,
            @PathVariable String lessonId,
            @PathVariable String commentId) {

        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.deleteLessonComment(DeleteEntityRequest.newBuilder()
                    .setCtx(ctx)
                    .setId(commentId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping(value = "/{courseId}/certificate", produces = MediaType.APPLICATION_PDF_VALUE)
    public Mono<ResponseEntity<byte[]>> downloadCertificate(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String courseId) {

        RequestContext ctx = buildContext(jwt);
        String learnerName = jwt.getClaimAsString("name");
        if (learnerName == null || learnerName.isBlank()) {
            learnerName = jwt.getClaimAsString("preferred_username");
        }
        if (learnerName == null || learnerName.isBlank()) {
            learnerName = "Verified Learner";
        }
        final String displayLearnerName = learnerName;

        return Mono.fromCallable(() -> {
            var enrollmentsResp = lmsStub.listUserEnrollments(ListEnrollmentsRequest.newBuilder()
                    .setCtx(ctx)
                    .build());

            var enrollmentOpt = enrollmentsResp.getEnrollmentsList().stream()
                    .filter(e -> courseId.equals(e.getCourseId()))
                    .findFirst();

            if (enrollmentOpt.isEmpty() || enrollmentOpt.get().getCompletionPercentage() < 100.0) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "Course must be 100% completed before downloading a certificate"
                );
            }

            var courseResp = lmsStub.getCourseDetails(GetCourseRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .build());

            String courseTitle = courseResp.getTitle();
            String verificationCode = "BNQ-" + courseId.substring(0, 8).toUpperCase()
                    + "-" + ctx.getUserId().substring(0, 8).toUpperCase();
            String issuedDate = LocalDate.now().format(DateTimeFormatter.ofPattern("MMMM d, yyyy"));

            byte[] pdfBytes = renderCertificatePdf(
                    displayLearnerName,
                    courseTitle,
                    issuedDate,
                    verificationCode
            );

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_PDF);
            headers.setContentDisposition(ContentDisposition.attachment()
                    .filename("Binaq_Certificate_" + courseTitle.replaceAll("[^a-zA-Z0-9]+", "_") + ".pdf")
                    .build());

            return new ResponseEntity<>(pdfBytes, headers, HttpStatus.OK);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private byte[] renderCertificatePdf(
            String learnerName,
            String courseTitle,
            String issuedDate,
            String verificationCode) throws Exception {

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document document = new Document(PageSize.A4.rotate(), 50, 50, 50, 50);
        PdfWriter writer = PdfWriter.getInstance(document, out);
        document.open();

        // Decorative double border
        PdfContentByte canvas = writer.getDirectContent();
        Rectangle outerBorder = new Rectangle(24, 24, PageSize.A4.rotate().getWidth() - 24, PageSize.A4.rotate().getHeight() - 24);
        outerBorder.setBorder(Rectangle.BOX);
        outerBorder.setBorderWidth(3f);
        outerBorder.setBorderColor(new Color(79, 70, 229)); // Indigo-600
        canvas.rectangle(outerBorder);

        Rectangle innerBorder = new Rectangle(32, 32, PageSize.A4.rotate().getWidth() - 32, PageSize.A4.rotate().getHeight() - 32);
        innerBorder.setBorder(Rectangle.BOX);
        innerBorder.setBorderWidth(1f);
        innerBorder.setBorderColor(new Color(16, 185, 129)); // Emerald-500
        canvas.rectangle(innerBorder);

        Font brandFont = new Font(Font.HELVETICA, 14, Font.BOLD, new Color(79, 70, 229));
        Font titleFont = new Font(Font.HELVETICA, 32, Font.BOLD, new Color(15, 23, 42));
        Font subtitleFont = new Font(Font.HELVETICA, 13, Font.NORMAL, new Color(100, 116, 139));
        Font nameFont = new Font(Font.TIMES_ROMAN, 30, Font.BOLDITALIC, new Color(15, 23, 42));
        Font courseFont = new Font(Font.HELVETICA, 20, Font.BOLD, new Color(5, 150, 105));
        Font metaFont = new Font(Font.HELVETICA, 10, Font.NORMAL, new Color(100, 116, 139));

        Paragraph brand = new Paragraph("BINAQ LEARNING PLATFORM", brandFont);
        brand.setAlignment(Element.ALIGN_CENTER);
        brand.setSpacingBefore(25f);
        document.add(brand);

        Paragraph header = new Paragraph("Certificate of Completion", titleFont);
        header.setAlignment(Element.ALIGN_CENTER);
        header.setSpacingBefore(12f);
        document.add(header);

        Paragraph presentedTo = new Paragraph("This certifies that", subtitleFont);
        presentedTo.setAlignment(Element.ALIGN_CENTER);
        presentedTo.setSpacingBefore(28f);
        document.add(presentedTo);

        Paragraph learner = new Paragraph(learnerName, nameFont);
        learner.setAlignment(Element.ALIGN_CENTER);
        learner.setSpacingBefore(10f);
        document.add(learner);

        Paragraph completedText = new Paragraph("has successfully completed all lessons and assessments for", subtitleFont);
        completedText.setAlignment(Element.ALIGN_CENTER);
        completedText.setSpacingBefore(18f);
        document.add(completedText);

        Paragraph course = new Paragraph(courseTitle, courseFont);
        course.setAlignment(Element.ALIGN_CENTER);
        course.setSpacingBefore(12f);
        document.add(course);

        Paragraph footer = new Paragraph(
                "Issued on " + issuedDate + "   •   Credential ID: " + verificationCode,
                metaFont
        );
        footer.setAlignment(Element.ALIGN_CENTER);
        footer.setSpacingBefore(48f);
        document.add(footer);

        document.close();
        return out.toByteArray();
    }


    private RequestContext buildContext(Jwt jwt) {
        String tenantId = resolveTenantId(jwt);
        String userId = (jwt != null && jwt.getSubject() != null && !jwt.getSubject().isBlank())
                ? jwt.getSubject()
                : "22222222-2222-2222-2222-222222222222";
        return RequestContext.newBuilder()
                .setTenantId(tenantId)
                .setUserId(userId)
                .build();
    }

    private String resolveTenantId(Jwt jwt) {
        if (jwt != null) {
            String claim = jwt.getClaimAsString("tenant_id");
            if (claim != null && !claim.isBlank()) {
                return claim;
            }
        }
        return "11111111-1111-1111-1111-111111111111";
    }

    private String detectFileType(String filename) {
        String lower = filename.toLowerCase();
        if (lower.endsWith(".pdf")) return "PDF";
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".svg") || lower.endsWith(".webp")) return "IMAGE";
        if (lower.endsWith(".zip") || lower.endsWith(".rs") || lower.endsWith(".java") || lower.endsWith(".go") || lower.endsWith(".ts") || lower.endsWith(".py")) return "CODE";
        return "OTHER";
    }
}
