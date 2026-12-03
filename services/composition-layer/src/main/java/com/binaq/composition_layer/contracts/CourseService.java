package com.binaq.composition_layer.contracts;

import com.binaq.composition_layer.dtos.*;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

public interface CourseService {
    Mono<ResponseEntity<List<CatalogCourseDto>>> listPublishedCourses(Jwt jwt);

    Mono<ResponseEntity<CourseDetailDto>> getCourseDetails(Jwt jwt, String courseId);

    Mono<ResponseEntity<Map<String, String>>> createCourse(Jwt jwt, CreateCoursePayload payload);

    Mono<ResponseEntity<Map<String, Boolean>>> updateCourse(Jwt jwt, String courseId, UpdateCoursePayload payload);

    Mono<ResponseEntity<Map<String, Boolean>>> deleteCourse(Jwt jwt, String courseId);

    Mono<ResponseEntity<Map<String, Boolean>>> updateModule(Jwt jwt, String courseId, String moduleId, UpdateModulePayload payload);

    Mono<ResponseEntity<Map<String, Boolean>>> deleteModule(Jwt jwt, String courseId, String moduleId);

    Mono<ResponseEntity<Map<String, String>>> addLesson(Jwt jwt, String courseId, AddLessonPayload payload);

    Mono<ResponseEntity<Map<String, Boolean>>> updateLesson(Jwt jwt, String courseId, String lessonId, UpdateLessonPayload payload);

    Mono<ResponseEntity<Map<String, Boolean>>> deleteLesson(Jwt jwt, String courseId, String lessonId);

    Mono<ResponseEntity<AttachmentDto>> uploadAttachment(Jwt jwt, FilePart filePart);

    Mono<ResponseEntity<Resource>> getAttachment(String tenantId, String filename);

    Mono<ResponseEntity<Map<String, String>>> enrollInCourse(Jwt jwt, String courseId);

    Mono<ResponseEntity<ProgressUpdateResponse>> updateLessonProgress(Jwt jwt, String courseId, String lessonId, ProgressUpdatePayload payload);

    Mono<ResponseEntity<CourseGradebookDto>> getCourseGradebook(Jwt jwt, String courseId);

    Mono<ResponseEntity<LearnerPerformanceDto>> getMyPerformance(Jwt jwt);

    Mono<ResponseEntity<List<LessonCommentDto>>> listLessonComments(Jwt jwt, String courseId, String lessonId);

    Mono<ResponseEntity<LessonCommentDto>> createLessonComment(Jwt jwt, String courseId, String lessonId, CreateCommentPayload payload);

    Mono<ResponseEntity<Map<String, Boolean>>> toggleCommentResolved(Jwt jwt, String courseId, String lessonId, String commentId, ResolveCommentPayload payload);

    Mono<ResponseEntity<Map<String, Boolean>>> deleteLessonComment(Jwt jwt, String courseId, String lessonId, String commentId);

    Mono<ResponseEntity<byte[]>> downloadCertificate(Jwt jwt, String courseId);
    Mono<ResponseEntity<List<OfficeHourSlotDto>>> listOfficeHourSlots(Jwt jwt, String courseId);
    Mono<ResponseEntity<OfficeHourSlotDto>> createOfficeHourSlot(Jwt jwt, String courseId, CreateOfficeHourSlotPayload body);
    Mono<ResponseEntity<Map<String, Boolean>>> deleteOfficeHourSlot(Jwt jwt, String courseId, String slotId);
    Mono<ResponseEntity<OfficeHourAppointmentDto>> bookOfficeHourSlot(Jwt jwt, String courseId, String slotId, BookOfficeHourPayload body);
    Mono<ResponseEntity<Map<String, Boolean>>> cancelOfficeHourAppointment(Jwt jwt, String courseId, String appointmentId);
    Mono<ResponseEntity<CourseReviewsSummaryDto>> listCourseReviews(Jwt jwt, String courseId);
    Mono<ResponseEntity<CourseReviewDto>> upsertCourseReview(Jwt jwt, String courseId, UpsertCourseReviewPayload body);
    Mono<ResponseEntity<QuizAttemptDto>> submitQuizAttempt(Jwt jwt, String courseId, String lessonId, SubmitQuizAttemptPayload body);
    Mono<ResponseEntity<List<QuizAttemptDto>>> listQuizAttempts(Jwt jwt, String courseId, String lessonId, boolean allStudents);
    Mono<ResponseEntity<QuizAttemptDto>> gradeQuizAttempt(Jwt jwt, String courseId, String lessonId, String attemptId, GradeQuizAttemptPayload body);
}
