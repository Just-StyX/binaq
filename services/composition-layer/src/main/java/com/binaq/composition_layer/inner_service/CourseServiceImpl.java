package com.binaq.composition_layer.inner_service;

import com.binaq.composition_layer.contracts.CourseService;
import com.binaq.composition_layer.dtos.*;
import com.binaq.proto.common.v1.RequestContext;
import com.binaq.proto.lms.v1.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.binaq.composition_layer.utils.CompositeLayerUtils.*;

@Service
public class CourseServiceImpl implements CourseService {
    private final LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub;
    private final String mediaStorageRoot;
    private  final RabbitTemplate rabbitTemplate;

    public CourseServiceImpl(LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub, @Value("${MEDIA_STORAGE_ROOT:/app/storage/media}") String mediaStorageRoot, RabbitTemplate rabbitTemplate) {
        this.lmsStub = lmsStub;
        this.mediaStorageRoot = mediaStorageRoot;
        this.rabbitTemplate = rabbitTemplate;
    }

    @Override
    public Mono<ResponseEntity<List<CatalogCourseDto>>> listPublishedCourses(Jwt jwt) {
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
                            c.getCompletionPercentage(),
                            c.getAverageRating(),
                            c.getReviewCount(),
                            c.getBillingType(),
                            c.getBillingInterval(),
                            c.getPriceCents(),
                            c.getCurrency(),
                            c.getAccessExpiresAt()
                    ))
                    .toList();

            return ResponseEntity.ok(courses);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<Map<String, String>>> enrollInCourse(Jwt jwt, String courseId) {
        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            try {
                var resp = lmsStub.enrollUser(EnrollUserRequest.newBuilder()
                        .setCtx(ctx)
                        .setCourseId(courseId)
                        .build());

                return ResponseEntity.ok(Map.of(
                        "enrollmentId", resp.getEnrollmentId(),
                        "status", resp.getStatus()
                ));
            } catch (io.grpc.StatusRuntimeException ex) {
                if (ex.getStatus().getCode() == io.grpc.Status.Code.PERMISSION_DENIED) {
                    throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, ex.getStatus().getDescription());
                }
                throw ex;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<ProgressUpdateResponse>> updateLessonProgress(Jwt jwt, String courseId, String lessonId, ProgressUpdatePayload body) {
        RequestContext ctx = buildContext(jwt);
        String studentName = resolveJwtDisplayName(jwt);
        String studentEmail = jwt != null && jwt.getClaimAsString("email") != null ? jwt.getClaimAsString("email") : "";

        return Mono.fromCallable(() -> {
            var builder = UpdateProgressRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .setLessonId(lessonId)
                    .setCompleted(body.completed())
                    .setStudentName(studentName)
                    .setStudentEmail(studentEmail);

            if (body.quizScore() != null) {
                builder.setQuizScore(body.quizScore());
            }

            if (body.watchTimeSeconds() != null && body.watchTimeSeconds() > 0) {
                builder.setWatchTimeSeconds(body.watchTimeSeconds());
            }

            var resp = lmsStub.updateLessonProgress(builder.build());

            publishLearningEvent("learning.progress", Map.of(
                    "tenant_id", ctx.getTenantId(),
                    "user_id", ctx.getUserId(),
                    "course_id", courseId,
                    "lesson_id", lessonId,
                    "completed", body.completed(),
                    "quiz_score", body.quizScore() != null ? body.quizScore() : -1.0,
                    "watch_time_seconds", body.watchTimeSeconds() != null ? body.watchTimeSeconds() : 0
            ));

            if (resp.getUpdatedCoursePercentage() >= 100.0) {
                publishLearningEvent("course.completed", Map.of(
                        "tenant_id", ctx.getTenantId(),
                        "user_id", ctx.getUserId(),
                        "course_id", courseId
                ));
            }

            return ResponseEntity.ok(new ProgressUpdateResponse(
                    resp.getSuccess(),
                    resp.getUpdatedCoursePercentage()
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<CourseGradebookDto>> getCourseGradebook(Jwt jwt, String courseId) {
        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.getCourseGradebook(GetCourseGradebookRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .build());

            List<StudentGradebookRowDto> students = resp.getStudentsList().stream()
                    .map(s -> new StudentGradebookRowDto(
                            s.getUserId(),
                            s.getStudentName(),
                            s.getStudentEmail(),
                            s.getStatus(),
                            s.getCompletionPct(),
                            s.getCompletedLessons(),
                            s.getTotalLessons(),
                            s.hasAverageQuizScore() ? s.getAverageQuizScore() : null,
                            s.getTotalQuizAttempts(),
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
                                            lg.getWatchTimeSeconds(),
                                            lg.getAttemptsList().stream()
                                                    .map(this::toAttemptDto)
                                                    .toList()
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

    @Override
    public Mono<ResponseEntity<Map<String, Boolean>>> updateCourse(Jwt jwt, String courseId, UpdateCoursePayload body) {
        RequestContext ctx = buildContext(jwt);
        long priceCents = body.priceCents() != null ? Math.max(0L, body.priceCents()) : 0L;
        String billingType = priceCents == 0 ? "FREE"
                : (body.billingType() != null && !body.billingType().isBlank()
                ? body.billingType().trim().toUpperCase()
                : "ONE_TIME");
        String billingInterval = "SUBSCRIPTION".equals(billingType)
                ? (body.billingInterval() != null && !body.billingInterval().isBlank()
                ? body.billingInterval().trim().toUpperCase()
                : "MONTHLY")
                : "";
        String currency = body.currency() != null && !body.currency().isBlank()
                ? body.currency().trim().toUpperCase()
                : "USD";

        return Mono.fromCallable(() -> {
            var resp = lmsStub.updateCourse(UpdateCourseRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .setTitle(body.title() != null ? body.title() : "")
                    .setDescription(body.description() != null ? body.description() : "")
                    .setBillingType(billingType)
                    .setBillingInterval(billingInterval)
                    .setPriceCents(priceCents)
                    .setCurrency(currency)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }


    @Override
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteCourse(Jwt jwt, String courseId) {
        RequestContext ctx = buildContext(jwt);
        return Mono.fromCallable(() -> {
            var resp = lmsStub.deleteCourse(DeleteEntityRequest.newBuilder()
                    .setCtx(ctx)
                    .setId(courseId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<Map<String, Boolean>>> updateModule(Jwt jwt, String courseId, String moduleId, UpdateModulePayload body) {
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

    @Override
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteModule(Jwt jwt, String courseId, String moduleId) {
        RequestContext ctx = buildContext(jwt);
        return Mono.fromCallable(() -> {
            var resp = lmsStub.deleteModule(DeleteEntityRequest.newBuilder()
                    .setCtx(ctx)
                    .setId(moduleId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteLesson(Jwt jwt, String courseId, String lessonId) {
        RequestContext ctx = buildContext(jwt);
        return Mono.fromCallable(() -> {
            var resp = lmsStub.deleteLesson(DeleteEntityRequest.newBuilder()
                    .setCtx(ctx)
                    .setId(lessonId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<Map<String, String>>> createCourse(Jwt jwt, CreateCoursePayload body) {
        RequestContext ctx = buildContext(jwt);
        String creatorName = resolveJwtDisplayName(jwt);
        String creatorEmail = jwt != null && jwt.getClaimAsString("email") != null ? jwt.getClaimAsString("email") : "";

        long priceCents = body.priceCents() != null ? Math.max(0L, body.priceCents()) : 0L;
        String billingType = priceCents == 0 ? "FREE"
                : (body.billingType() != null && !body.billingType().isBlank()
                ? body.billingType().trim().toUpperCase()
                : "ONE_TIME");
        String billingInterval = "SUBSCRIPTION".equals(billingType)
                ? (body.billingInterval() != null && !body.billingInterval().isBlank()
                ? body.billingInterval().trim().toUpperCase()
                : "MONTHLY")
                : "";
        String currency = body.currency() != null && !body.currency().isBlank()
                ? body.currency().trim().toUpperCase()
                : "USD";

        return Mono.fromCallable(() -> {
            var grpcReq = CreateCourseRequest.newBuilder()
                    .setCtx(ctx)
                    .setTitle(body.title() != null ? body.title() : "")
                    .setDescription(body.description() != null ? body.description() : "")
                    .setAutoEnrollCreator(true)
                    .setBillingType(billingType)
                    .setBillingInterval(billingInterval)
                    .setPriceCents(priceCents)
                    .setCurrency(currency)
                    .setCreatorName(creatorName)
                    .setCreatorEmail(creatorEmail)
                    .build();

            var resp = lmsStub.createCourse(grpcReq);
            return ResponseEntity.ok(Map.of(
                    "courseId", resp.getCourseId(),
                    "status", resp.getStatus()
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<Map<String, Boolean>>> updateLesson(Jwt jwt, String courseId, String lessonId, UpdateLessonPayload body) {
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

    @Override
    public Mono<ResponseEntity<LearnerPerformanceDto>> getMyPerformance(Jwt jwt) {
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
    @Override
    public Mono<ResponseEntity<CourseDetailDto>> getCourseDetails(Jwt jwt, String courseId) {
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
                    modules,
                    resp.getBillingType(),
                    resp.getBillingInterval(),
                    resp.getPriceCents(),
                    resp.getCurrency(),
                    resp.getHasActiveAccess(),
                    resp.getAccessExpiresAt()
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<Map<String, String>>> addLesson(Jwt jwt, String courseId, AddLessonPayload body) {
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

    @Override
    public Mono<ResponseEntity<AttachmentDto>> uploadAttachment(Jwt jwt, FilePart filePart) {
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

    @Override
    public Mono<ResponseEntity<Resource>> getAttachment(String tenantId, String filename) {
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

    @Override
    public Mono<ResponseEntity<List<LessonCommentDto>>> listLessonComments(Jwt jwt, String courseId, String lessonId) {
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

    @Override
    public Mono<ResponseEntity<LessonCommentDto>> createLessonComment(Jwt jwt, String courseId, String lessonId, CreateCommentPayload body) {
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
            String stringBody = body.body() != null ? body.body() : "";
            var c = lmsStub.createLessonComment(CreateLessonCommentRequest.newBuilder()
                    .setCtx(ctx)
                    .setLessonId(lessonId)
                    .setParentId(body.parentId() != null ? body.parentId() : "")
                    .setAuthorName(authorName)
                    .setAuthorRole(authorRole)
                    .setBody(stringBody)
                    .build());

            publishLearningEvent("lesson.comment.created", Map.of(
                    "tenant_id", ctx.getTenantId(),
                    "user_id", ctx.getUserId(),
                    "author_name", authorName,
                    "author_role", authorRole,
                    "course_id", courseId,
                    "lesson_id", lessonId,
                    "body", stringBody
            ));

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

    @Override
    public Mono<ResponseEntity<Map<String, Boolean>>> toggleCommentResolved(Jwt jwt, String courseId, String lessonId, String commentId, ResolveCommentPayload body) {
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

    @Override
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteLessonComment(Jwt jwt, String courseId, String lessonId, String commentId) {
        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.deleteLessonComment(DeleteEntityRequest.newBuilder()
                    .setCtx(ctx)
                    .setId(commentId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<byte[]>> downloadCertificate(Jwt jwt, String courseId) {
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

    @Override
    public Mono<ResponseEntity<List<OfficeHourSlotDto>>> listOfficeHourSlots(Jwt jwt, String courseId) {
        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.listOfficeHourSlots(ListOfficeHourSlotsRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .build());

            List<OfficeHourSlotDto> slots = resp.getSlotsList().stream()
                    .map(this::toSlotDto)
                    .toList();

            return ResponseEntity.ok(slots);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<OfficeHourSlotDto>> createOfficeHourSlot(
            Jwt jwt,
            String courseId,
            CreateOfficeHourSlotPayload body) {
        RequestContext ctx = buildContext(jwt);
        String instructorName = resolveJwtDisplayName(jwt);
        long rateCents = body.hourlyRateCents() != null ? Math.max(0L, body.hourlyRateCents()) : 0L;
        String currency = body.currency() != null && !body.currency().isBlank()
                ? body.currency().trim().toUpperCase()
                : "USD";

        return Mono.fromCallable(() -> {
            var slot = lmsStub.createOfficeHourSlot(CreateOfficeHourSlotRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .setInstructorName(instructorName)
                    .setStartsAtIso(body.startsAtIso() != null ? body.startsAtIso() : "")
                    .setEndsAtIso(body.endsAtIso() != null ? body.endsAtIso() : "")
                    .setNotes(body.notes() != null ? body.notes() : "")
                    .setHourlyRateCents(rateCents)
                    .setCurrency(currency)
                    .build());

            return ResponseEntity.ok(toSlotDto(slot));
        }).subscribeOn(Schedulers.boundedElastic());
    }


    @Override
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteOfficeHourSlot(
            Jwt jwt,
            String courseId,
            String slotId) {
        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.deleteOfficeHourSlot(DeleteEntityRequest.newBuilder()
                    .setCtx(ctx)
                    .setId(slotId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<OfficeHourAppointmentDto>> bookOfficeHourSlot(
            Jwt jwt,
            String courseId,
            String slotId,
            BookOfficeHourPayload body) {
        RequestContext ctx = buildContext(jwt);
        String studentName = resolveJwtDisplayName(jwt);
        String studentEmail = jwt.getClaimAsString("email") != null ? jwt.getClaimAsString("email") : "";

        return Mono.fromCallable(() -> {
            var slotsResp = lmsStub.listOfficeHourSlots(ListOfficeHourSlotsRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .build());

            var targetSlotOpt = slotsResp.getSlotsList().stream()
                    .filter(s -> slotId.equals(s.getId()))
                    .findFirst();

            try {
                var appt = lmsStub.bookOfficeHourSlot(BookOfficeHourSlotRequest.newBuilder()
                        .setCtx(ctx)
                        .setSlotId(slotId)
                        .setStudentName(studentName)
                        .setStudentEmail(studentEmail)
                        .setAgenda(body.agenda() != null ? body.agenda() : "")
                        .build());

                targetSlotOpt.ifPresent(slot -> publishLearningEvent("office_hours.booked", Map.of(
                        "tenant_id", ctx.getTenantId(),
                        "user_id", ctx.getUserId(),
                        "instructor_id", slot.getInstructorId(),
                        "course_id", courseId,
                        "student_name", studentName,
                        "student_email", studentEmail,
                        "starts_at", slot.getStartsAt(),
                        "room_url", "/live/" + appt.getRoomId(),
                        "agenda", appt.getAgenda()
                )));

                return ResponseEntity.ok(toAppointmentDto(appt));
            } catch (io.grpc.StatusRuntimeException ex) {
                if (ex.getStatus().getCode() == io.grpc.Status.Code.ALREADY_EXISTS) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "This office hour slot was just booked by another student");
                }
                if (ex.getStatus().getCode() == io.grpc.Status.Code.PERMISSION_DENIED) { throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, ex.getStatus().getDescription()); }
                throw ex;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<Map<String, Boolean>>> cancelOfficeHourAppointment(
            Jwt jwt,
            String courseId,
            String appointmentId) {
        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.cancelOfficeHourAppointment(CancelOfficeHourAppointmentRequest.newBuilder()
                    .setCtx(ctx)
                    .setAppointmentId(appointmentId)
                    .build());
            return ResponseEntity.ok(Map.of("success", resp.getSuccess()));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<CourseReviewsSummaryDto>> listCourseReviews(Jwt jwt, String courseId) {
        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var resp = lmsStub.listCourseReviews(ListCourseReviewsRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .build());

            List<CourseReviewDto> reviews = resp.getReviewsList().stream()
                    .map(r -> new CourseReviewDto(
                            r.getId(),
                            r.getCourseId(),
                            r.getUserId(),
                            r.getReviewerName(),
                            r.getRating(),
                            r.getComment(),
                            r.getUpdatedAt()
                    ))
                    .toList();

            return ResponseEntity.ok(new CourseReviewsSummaryDto(
                    resp.getAverageRating(),
                    resp.getReviewCount(),
                    reviews
            ));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<CourseReviewDto>> upsertCourseReview(
            Jwt jwt,
            String courseId,
            UpsertCourseReviewPayload body) {
        RequestContext ctx = buildContext(jwt);
        String reviewerName = resolveJwtDisplayName(jwt);

        return Mono.fromCallable(() -> {
            try {
                var item = lmsStub.upsertCourseReview(UpsertCourseReviewRequest.newBuilder()
                        .setCtx(ctx)
                        .setCourseId(courseId)
                        .setReviewerName(reviewerName)
                        .setRating(body.rating())
                        .setComment(body.comment() != null ? body.comment() : "")
                        .build());

                return ResponseEntity.ok(new CourseReviewDto(
                        item.getId(),
                        item.getCourseId(),
                        item.getUserId(),
                        item.getReviewerName(),
                        item.getRating(),
                        item.getComment(),
                        item.getUpdatedAt()
                ));
            } catch (io.grpc.StatusRuntimeException ex) {
                if (ex.getStatus().getCode() == io.grpc.Status.Code.PERMISSION_DENIED) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, ex.getStatus().getDescription());
                }
                if (ex.getStatus().getCode() == io.grpc.Status.Code.INVALID_ARGUMENT) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getStatus().getDescription());
                }
                throw ex;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<QuizAttemptDto>> submitQuizAttempt(Jwt jwt, String courseId, String lessonId, SubmitQuizAttemptPayload body) {
        RequestContext ctx = buildContext(jwt);
        String studentName = resolveJwtDisplayName(jwt);
        String studentEmail = jwt != null && jwt.getClaimAsString("email") != null ? jwt.getClaimAsString("email") : "";

        return Mono.fromCallable(() -> {
            var reqBuilder = SubmitQuizAttemptRequest.newBuilder()
                    .setCtx(ctx)
                    .setCourseId(courseId)
                    .setLessonId(lessonId)
                    .setStudentName(studentName)
                    .setStudentEmail(studentEmail)
                    .setScorePct(body.scorePct())
                    .setHasOpenEnded(body.hasOpenEnded());

            if (body.answers() != null) {
                for (QuizAnswerEntryDto a : body.answers()) {
                    reqBuilder.addAnswers(toAnswerProto(a));
                }
            }

            var item = lmsStub.submitQuizAttempt(reqBuilder.build());

            publishLearningEvent("learning.progress", Map.of(
                    "tenant_id", ctx.getTenantId(),
                    "user_id", ctx.getUserId(),
                    "course_id", courseId,
                    "lesson_id", lessonId,
                    "completed", true,
                    "quiz_score", body.scorePct(),
                    "watch_time_seconds", 0
            ));

            return ResponseEntity.ok(toAttemptDto(item));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<List<QuizAttemptDto>>> listQuizAttempts(
            Jwt jwt,
            String courseId,
            String lessonId,
            boolean allStudents) {
        RequestContext ctx = buildContext(jwt);

        boolean canViewAll = allStudents && extractRealmRoles(jwt).stream().anyMatch(r ->
                "INSTRUCTOR".equalsIgnoreCase(r)
                        || "ADMIN".equalsIgnoreCase(r)
                        || "ADMINISTRATION".equalsIgnoreCase(r));

        return Mono.fromCallable(() -> {
            var resp = lmsStub.listQuizAttempts(ListQuizAttemptsRequest.newBuilder()
                    .setCtx(ctx)
                    .setLessonId(lessonId)
                    .setAllStudents(canViewAll)
                    .build());

            List<QuizAttemptDto> attempts = resp.getAttemptsList().stream()
                    .map(this::toAttemptDto)
                    .toList();

            return ResponseEntity.ok(attempts);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<ResponseEntity<QuizAttemptDto>> gradeQuizAttempt(
            Jwt jwt,
            String courseId,
            String lessonId,
            String attemptId,
            GradeQuizAttemptPayload body) {
        RequestContext ctx = buildContext(jwt);

        return Mono.fromCallable(() -> {
            var reqBuilder = GradeQuizAttemptRequest.newBuilder()
                    .setCtx(ctx)
                    .setAttemptId(attemptId)
                    .setUpdatedScorePct(body.updatedScorePct())
                    .setInstructorFeedback(body.instructorFeedback() != null ? body.instructorFeedback() : "");

            if (body.gradedAnswers() != null) {
                for (QuizAnswerEntryDto a : body.gradedAnswers()) {
                    reqBuilder.addGradedAnswers(toAnswerProto(a));
                }
            }

            var item = lmsStub.gradeQuizAttempt(reqBuilder.build());
            return ResponseEntity.ok(toAttemptDto(item));
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private QuizAnswerEntry toAnswerProto(QuizAnswerEntryDto a) {
        var builder = QuizAnswerEntry.newBuilder()
                .setQuestionId(a.questionId() != null ? a.questionId() : "")
                .setPromptMarkdown(a.promptMarkdown() != null ? a.promptMarkdown() : "")
                .setQuestionType(a.questionType() != null ? a.questionType() : "SINGLE_CHOICE")
                .setOpenAnswerText(a.openAnswerText() != null ? a.openAnswerText() : "")
                .setIsCorrect(a.isCorrect())
                .setPointsAwarded(a.pointsAwarded());

        if (a.selectedOptionIds() != null) {
            builder.addAllSelectedOptionIds(a.selectedOptionIds());
        }
        return builder.build();
    }

    private QuizAttemptDto toAttemptDto(QuizAttemptItem item) {
        List<QuizAnswerEntryDto> answers = item.getAnswersList().stream()
                .map(a -> new QuizAnswerEntryDto(
                        a.getQuestionId(),
                        a.getPromptMarkdown(),
                        a.getQuestionType(),
                        a.getSelectedOptionIdsList(),
                        a.getOpenAnswerText(),
                        a.getIsCorrect(),
                        a.getPointsAwarded()
                ))
                .toList();

        return new QuizAttemptDto(
                item.getId(),
                item.getCourseId(),
                item.getLessonId(),
                item.getUserId(),
                item.getStudentName(),
                item.getScorePct(),
                item.getStatus(),
                answers,
                item.getInstructorFeedback(),
                item.getSubmittedAt(),
                item.getGradedAt()
        );
    }


    private OfficeHourSlotDto toSlotDto(OfficeHourSlotItem s) {
        return new OfficeHourSlotDto(
                s.getId(),
                s.getCourseId(),
                s.getInstructorId(),
                s.getInstructorName(),
                s.getStartsAt(),
                s.getEndsAt(),
                s.getNotes(),
                s.getIsBooked(),
                s.hasAppointment() ? toAppointmentDto(s.getAppointment()) : null,
                s.getHourlyRateCents(),
                s.getSlotPriceCents(),
                s.getCurrency()
        );
    }

    private OfficeHourAppointmentDto toAppointmentDto(OfficeHourAppointmentItem a) {
        return new OfficeHourAppointmentDto(
                a.getId(),
                a.getSlotId(),
                a.getStudentId(),
                a.getStudentName(),
                a.getStudentEmail(),
                a.getAgenda(),
                a.getRoomId(),
                a.getStatus(),
                a.getBookedAt()
        );
    }

    private String resolveJwtDisplayName(Jwt jwt) {
        if (jwt == null) return "User";
        String name = jwt.getClaimAsString("name");
        if (name != null && !name.isBlank()) return name;
        String username = jwt.getClaimAsString("preferred_username");
        return (username != null && !username.isBlank()) ? username : jwt.getSubject();
    }


    private void publishLearningEvent(String routingKey, Map<String, Object> payload) {
        try {
            rabbitTemplate.convertAndSend("binaq.events", routingKey, payload);
        } catch (Exception e) {
            // Non-blocking: never fail primary LMS action if broker is briefly busy
        }
    }

}
