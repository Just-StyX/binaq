package com.binaq.composition_layer;

import com.binaq.composition_layer.dtos.*;
import com.binaq.composition_layer.inner_service.CourseServiceImpl;
import com.binaq.proto.lms.v1.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;
import reactor.test.StepVerifier;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CourseServiceImplTest {

    @Mock
    private LmsCoreServiceGrpc.LmsCoreServiceBlockingStub lmsStub;

    private RabbitTemplate rabbitTemplate;

    @TempDir
    Path tempMediaRoot;

    private CourseServiceImpl courseService;

    @BeforeEach
    void setUp() {
        courseService = new CourseServiceImpl(lmsStub, tempMediaRoot.toString(), rabbitTemplate);
    }

    @Test
    void getCourseDetails_mapsTypedAttachmentsQuizQuestionsAndScores() {
        Jwt jwt = buildJwt("student-123", "learner1", "Alex Learner", List.of("STUDENT"));

        AttachmentItem attachmentProto = AttachmentItem.newBuilder()
                .setName("architecture.pdf")
                .setFileType("PDF")
                .setUrl("/api/v1/courses/attachments/t1/architecture.pdf")
                .build();

        QuizOption optionProto = QuizOption.newBuilder()
                .setId("opt-1")
                .setText("Ownership & Borrowing")
                .setImageUrl("")
                .setIsCorrect(true)
                .build();

        QuizQuestion questionProto = QuizQuestion.newBuilder()
                .setId("q-1")
                .setPromptMarkdown("Which feature prevents data races in Rust?")
                .setQuestionType("SINGLE_CHOICE")
                .setImageUrl("")
                .setMediaId("")
                .addOptions(optionProto)
                .setExpectedAnswer("")
                .build();

        Lesson lessonProto = Lesson.newBuilder()
                .setId("lesson-1")
                .setTitle("Memory Safety in Rust")
                .setContentType("QUIZ")
                .setMediaId("media-42")
                .setOrderIndex(1)
                .setIsCompleted(true)
                .setContentMarkdown("# Ownership Rules")
                .addAttachments(attachmentProto)
                .addQuizQuestions(questionProto)
                .setQuizScore(92.5)
                .build();

        com.binaq.proto.lms.v1.Module moduleProto = com.binaq.proto.lms.v1.Module.newBuilder()
                .setId("mod-1")
                .setTitle("Module 1")
                .setOrderIndex(1)
                .addLessons(lessonProto)
                .build();

        CourseResponse grpcResp = CourseResponse.newBuilder()
                .setId("course-101")
                .setTitle("Systems Engineering")
                .setDescription("Rust & Go Microservices")
                .setInstructorId("inst-99")
                .addModules(moduleProto)
                .build();

        when(lmsStub.getCourseDetails(any(GetCourseRequest.class))).thenReturn(grpcResp);

        StepVerifier.create(courseService.getCourseDetails(jwt, "course-101"))
                .assertNext((ResponseEntity<CourseDetailDto> entity) -> {
                    assertThat(entity.getStatusCode()).isEqualTo(HttpStatus.OK);
                    CourseDetailDto dto = entity.getBody();
                    assertThat(dto).isNotNull();
                    assertThat(dto.id()).isEqualTo("course-101");
                    assertThat(dto.title()).isEqualTo("Systems Engineering");
                    assertThat(dto.modules()).hasSize(1);

                    LessonDto lesson = dto.modules().getFirst().lessons().getFirst();
                    assertThat(lesson.title()).isEqualTo("Memory Safety in Rust");
                    assertThat(lesson.isCompleted()).isTrue();
                    assertThat(lesson.quizScore()).isEqualTo(92.5);
                    assertThat(lesson.attachments()).hasSize(1);
                    assertThat(lesson.attachments().getFirst().name()).isEqualTo("architecture.pdf");
                    assertThat(lesson.quizQuestions()).hasSize(1);
                    assertThat(lesson.quizQuestions().getFirst().options()).hasSize(1);
                    assertThat(lesson.quizQuestions().getFirst().options().getFirst().isCorrect()).isTrue();
                })
                .verifyComplete();
    }

    @Test
    void createLessonComment_assignsInstructorBadgeWhenJwtContainsInstructorRole() {
        Jwt instructorJwt = buildJwt("inst-111", "prof_ada", "Ada Lovelace", List.of("INSTRUCTOR"));

        LessonCommentItem grpcCreated = LessonCommentItem.newBuilder()
                .setId("comment-1")
                .setLessonId("lesson-1")
                .setParentId("")
                .setUserId("inst-111")
                .setAuthorName("prof_ada")
                .setAuthorRole("INSTRUCTOR")
                .setBody("Check the borrow checker diagram above.")
                .setIsResolved(false)
                .setCreatedAt("2026-11-20T13:00:00Z")
                .build();

        when(lmsStub.createLessonComment(any(CreateLessonCommentRequest.class))).thenReturn(grpcCreated);

        StepVerifier.create(courseService.createLessonComment(
                        instructorJwt,
                        "course-1",
                        "lesson-1",
                        new CreateCommentPayload("", "Check the borrow checker diagram above.")))
                .assertNext((ResponseEntity<LessonCommentDto> entity) -> {
                    assertThat(entity.getStatusCode()).isEqualTo(HttpStatus.OK);
                    LessonCommentDto dto = entity.getBody();
                    assertThat(dto).isNotNull();
                    assertThat(dto.authorName()).isEqualTo("prof_ada");
                    assertThat(dto.authorRole()).isEqualTo("INSTRUCTOR");
                })
                .verifyComplete();

        ArgumentCaptor<CreateLessonCommentRequest> captor = ArgumentCaptor.forClass(CreateLessonCommentRequest.class);
        verify(lmsStub).createLessonComment(captor.capture());
        assertThat(captor.getValue().getAuthorRole()).isEqualTo("INSTRUCTOR");
        assertThat(captor.getValue().getAuthorName()).isEqualTo("prof_ada");
    }

    @Test
    void createLessonComment_assignsStudentBadgeForRegularLearners() {
        Jwt studentJwt = buildJwt("stu-222", "learner1", "Sam Student", List.of("STUDENT"));

        LessonCommentItem grpcCreated = LessonCommentItem.newBuilder()
                .setId("comment-2")
                .setLessonId("lesson-1")
                .setParentId("")
                .setUserId("stu-222")
                .setAuthorName("learner1")
                .setAuthorRole("STUDENT")
                .setBody("How does Arc<Mutex<T>> differ from RwLock?")
                .setIsResolved(false)
                .setCreatedAt("2026-11-20T13:05:00Z")
                .build();

        when(lmsStub.createLessonComment(any(CreateLessonCommentRequest.class))).thenReturn(grpcCreated);

        StepVerifier.create(courseService.createLessonComment(
                        studentJwt,
                        "course-1",
                        "lesson-1",
                        new CreateCommentPayload("", "How does Arc<Mutex<T>> differ from RwLock?")))
                .assertNext(entity -> assertThat(entity.getBody().authorRole()).isEqualTo("STUDENT"))
                .verifyComplete();

        ArgumentCaptor<CreateLessonCommentRequest> captor = ArgumentCaptor.forClass(CreateLessonCommentRequest.class);
        verify(lmsStub).createLessonComment(captor.capture());
        assertThat(captor.getValue().getAuthorRole()).isEqualTo("STUDENT");
    }

    @Test
    void downloadCertificate_returns403ForbiddenWhenCourseNot100PercentCompleted() {
        Jwt studentJwt = buildJwt("user-12345678", "learner1", "Sam Student", List.of("STUDENT"));

        EnrollmentSummary partial = EnrollmentSummary.newBuilder()
                .setCourseId("course-12345678")
                .setCompletionPercentage(80.0)
                .build();

        when(lmsStub.listUserEnrollments(any(ListEnrollmentsRequest.class)))
                .thenReturn(ListEnrollmentsResponse.newBuilder().addEnrollments(partial).build());

        StepVerifier.create(courseService.downloadCertificate(studentJwt, "course-12345678"))
                .expectErrorSatisfies(err -> {
                    assertThat(err).isInstanceOf(ResponseStatusException.class);
                    assertThat(((ResponseStatusException) err).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
                })
                .verify();
    }

    @Test
    void downloadCertificate_returnsValidPdfAttachmentWhenCourse100PercentCompleted() {
        Jwt studentJwt = buildJwt("user-12345678", "learner1", "Sam Student", List.of("STUDENT"));

        EnrollmentSummary completed = EnrollmentSummary.newBuilder()
                .setCourseId("course-12345678")
                .setCompletionPercentage(100.0)
                .build();

        CourseResponse courseResp = CourseResponse.newBuilder()
                .setId("course-12345678")
                .setTitle("Distributed Systems")
                .build();
        when(lmsStub.listUserEnrollments(any(ListEnrollmentsRequest.class)))
                .thenReturn(ListEnrollmentsResponse.newBuilder().addEnrollments(completed).build());
        when(lmsStub.getCourseDetails(any(GetCourseRequest.class))).thenReturn(courseResp);
        StepVerifier.create(courseService.downloadCertificate(studentJwt, "course-12345678"))
                .assertNext((ResponseEntity<byte[]> entity) -> {
                    assertThat(entity.getStatusCode()).isEqualTo(HttpStatus.OK);
                    assertThat(entity.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
                    assertThat(entity.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                            .contains("Binaq_Certificate_Distributed_Systems.pdf");
                    byte[] pdfBytes = entity.getBody();
                    assertThat(pdfBytes).isNotNull().isNotEmpty();
                    assertThat(new String(pdfBytes, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
                })
                .verifyComplete();
    }
    @Test
    void getAttachment_preventsDirectoryTraversalAndStripsUuidPrefix() throws IOException {
        Path tenantDir = tempMediaRoot.resolve("attachments").resolve("tenant-1");
        Files.createDirectories(tenantDir);
        String storedName = "12345678-1234-1234-1234-123456789012-lecture_notes.pdf";
        Files.writeString(tenantDir.resolve(storedName), "%PDF-1.4 mock content");
// 1. Valid PDF download strips UUID prefix and sets inline disposition
        StepVerifier.create(courseService.getAttachment("tenant-1", storedName))
                .assertNext((ResponseEntity entity) -> {
                    assertThat(entity.getStatusCode()).isEqualTo(HttpStatus.OK);
                    assertThat(entity.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
                    assertThat(entity.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                            .contains("inline")
                            .contains("lecture_notes.pdf");
                })
                .verifyComplete();
// 2. Directory traversal attempt returns 404 Not Found
        StepVerifier.create(courseService.getAttachment("tenant-1", "../../etc/passwd"))
                .assertNext(entity -> assertThat(entity.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND))
                .verifyComplete();
    }
    @Test
    void getCourseGradebookAndMyPerformance_mapOptionalScoresCleanly() {
        Jwt jwt = buildJwt("inst-1", "prof", "Prof", List.of("INSTRUCTOR"));
        StudentGradebookRow rowNoQuiz = StudentGradebookRow.newBuilder()
                .setUserId("student-a")
                .setStatus("ACTIVE")
                .setCompletionPct(50.0)
                .setCompletedLessons(1)
                .setTotalLessons(2)
                .setTotalWatchTimeSeconds(450)
                .build();
        CourseGradebookResponse gbResp = CourseGradebookResponse.newBuilder()
                .setCourseId("course-1")
                .setCourseTitle("Cloud Architecture")
                .setTotalEnrolled(1)
                .setAverageCompletionPct(50.0)
                .addStudents(rowNoQuiz)
                .build();
        when(lmsStub.getCourseGradebook(any(GetCourseGradebookRequest.class))).thenReturn(gbResp);
        StepVerifier.create(courseService.getCourseGradebook(jwt, "course-1"))
                .assertNext(entity -> {
                    CourseGradebookDto dto = entity.getBody();
                    assertThat(dto).isNotNull();
                    assertThat(dto.averageQuizScore()).isNull();
                    assertThat(dto.students().getFirst().averageQuizScore()).isNull();
                    assertThat(dto.students().getFirst().totalWatchTimeSeconds()).isEqualTo(450);
                })
                .verifyComplete();
        LearnerPerformanceResponse perfResp = LearnerPerformanceResponse.newBuilder()
                .setTotalEnrolledCourses(3)
                .setCompletedCourses(1)
                .setOverallCompletionPct(66.7)
                .setOverallQuizAverage(91.0)
                .setTotalWatchTimeSeconds(2400)
                .setTotalQuizzesTaken(4)
                .build();
        when(lmsStub.getLearnerPerformance(any(GetLearnerPerformanceRequest.class))).thenReturn(perfResp);
        StepVerifier.create(courseService.getMyPerformance(jwt))
                .assertNext(entity -> {
                    LearnerPerformanceDto dto = entity.getBody();
                    assertThat(dto).isNotNull();
                    assertThat(dto.overallQuizAverage()).isEqualTo(91.0);
                    assertThat(dto.totalWatchTimeSeconds()).isEqualTo(2400);
                    assertThat(dto.completedCourses()).isEqualTo(1);
                })
                .verifyComplete();
    }
    private Jwt buildJwt(String subject, String username, String fullName, List roles) {
        return new Jwt(
                "mock-token",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of("alg", "none"),
                Map.of(
                        "sub", subject,
                        "tenant_id", "11111111-1111-1111-1111-111111111111",
                        "preferred_username", username,
                        "name", fullName,
                        "realm_access", Map.of("roles", roles)
                )
        );
    }
}
