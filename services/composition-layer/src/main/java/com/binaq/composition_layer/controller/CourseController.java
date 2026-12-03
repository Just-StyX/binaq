package com.binaq.composition_layer.controller;

import com.binaq.composition_layer.contracts.CourseService;
import com.binaq.composition_layer.dtos.*;
import com.binaq.proto.lms.v1.*;
import org.openpdf.text.*;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/courses")
public class CourseController {
    private final CourseService courseService;

    public CourseController(CourseService courseService) {
        this.courseService = courseService;
    }

    @GetMapping
    public Mono<ResponseEntity<List<CatalogCourseDto>>> listPublishedCourses(@AuthenticationPrincipal Jwt jwt) {
        return courseService.listPublishedCourses(jwt);
    }

    @PostMapping("/{courseId}/enroll")
    public Mono<ResponseEntity<Map<String, String>>> enrollInCourse(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId) {
        return courseService.enrollInCourse(jwt, courseId);
    }

    @PostMapping("/{courseId}/lessons/{lessonId}/progress")
    public Mono<ResponseEntity<ProgressUpdateResponse>> updateLessonProgress(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String lessonId, @RequestBody ProgressUpdatePayload body) {
        return courseService.updateLessonProgress(jwt, courseId, lessonId, body);
    }

    @GetMapping("/{courseId}/gradebook")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<CourseGradebookDto>> getCourseGradebook(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId) {
        return courseService.getCourseGradebook(jwt, courseId);
    }

    @PutMapping("/{courseId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> updateCourse(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @RequestBody UpdateCoursePayload body) {
        return courseService.updateCourse(jwt, courseId, body);
    }

    @DeleteMapping("/{courseId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteCourse(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId) {
        return courseService.deleteCourse(jwt, courseId);
    }

    @PutMapping("/{courseId}/modules/{moduleId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> updateModule(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String moduleId, @RequestBody UpdateModulePayload body) {
        return courseService.updateModule(jwt, courseId, moduleId, body);
    }

    @DeleteMapping("/{courseId}/modules/{moduleId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteModule(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String moduleId) {
        return courseService.deleteModule(jwt, courseId, moduleId);
    }

    @DeleteMapping("/{courseId}/lessons/{lessonId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteLesson(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String lessonId) {
        return courseService.deleteLesson(jwt, courseId, lessonId);
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, String>>> createCourse(@AuthenticationPrincipal Jwt jwt, @RequestBody CreateCoursePayload body) {
        return courseService.createCourse(jwt, body);
    }

    @PutMapping("/{courseId}/lessons/{lessonId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> updateLesson(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String lessonId, @RequestBody UpdateLessonPayload body) {
        return courseService.updateLesson(jwt, courseId, lessonId, body);
    }

    @GetMapping("/me/performance")
    public Mono<ResponseEntity<LearnerPerformanceDto>> getMyPerformance(@AuthenticationPrincipal Jwt jwt) {
        return courseService.getMyPerformance(jwt);
    }

    @GetMapping("/{courseId}")
    public Mono<ResponseEntity<CourseDetailDto>> getCourseDetails(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId) {
        return courseService.getCourseDetails(jwt, courseId);
    }

    @PostMapping("/{courseId}/lessons")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, String>>> addLesson(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @RequestBody AddLessonPayload body) {
        return courseService.addLesson(jwt, courseId, body);
    }

    @PostMapping(value = "/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<AttachmentDto>> uploadAttachment(@AuthenticationPrincipal Jwt jwt, @RequestPart("file") FilePart filePart) {
        return courseService.uploadAttachment(jwt, filePart);
    }

    @GetMapping("/attachments/{tenantId}/{filename}")
    public Mono<ResponseEntity<Resource>> getAttachment(@PathVariable String tenantId, @PathVariable String filename) {
        return courseService.getAttachment(tenantId, filename);
    }

    @GetMapping("/{courseId}/lessons/{lessonId}/comments")
    public Mono<ResponseEntity<List<LessonCommentDto>>> listLessonComments(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String lessonId) {
        return courseService.listLessonComments(jwt, courseId, lessonId);
    }

    @PostMapping("/{courseId}/lessons/{lessonId}/comments")
    public Mono<ResponseEntity<LessonCommentDto>> createLessonComment(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String lessonId, @RequestBody CreateCommentPayload body) {
        return courseService.createLessonComment(jwt, courseId, lessonId, body);
    }

    @PutMapping("/{courseId}/lessons/{lessonId}/comments/{commentId}/resolve")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> toggleCommentResolved(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String lessonId, @PathVariable String commentId, @RequestBody ResolveCommentPayload body) {
        return courseService.toggleCommentResolved(jwt, courseId, lessonId, commentId, body);
    }

    @DeleteMapping("/{courseId}/lessons/{lessonId}/comments/{commentId}")
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteLessonComment(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String lessonId, @PathVariable String commentId) {
        return courseService.deleteLessonComment(jwt, courseId, lessonId, commentId);
    }

    @GetMapping(value = "/{courseId}/certificate", produces = MediaType.APPLICATION_PDF_VALUE)
    public Mono<ResponseEntity<byte[]>> downloadCertificate(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId) {
        return courseService.downloadCertificate(jwt, courseId);
    }

    @GetMapping("/{courseId}/office-hours")
    public Mono<ResponseEntity<List<OfficeHourSlotDto>>> listOfficeHourSlots(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId) {
        return courseService.listOfficeHourSlots(jwt, courseId);
    }

    @PostMapping("/{courseId}/office-hours")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<OfficeHourSlotDto>> createOfficeHourSlot(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @RequestBody CreateOfficeHourSlotPayload body) {
        return courseService.createOfficeHourSlot(jwt, courseId, body);
    }

    @DeleteMapping("/{courseId}/office-hours/{slotId}")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<Map<String, Boolean>>> deleteOfficeHourSlot(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String slotId) {
        return courseService.deleteOfficeHourSlot(jwt, courseId, slotId);
    }

    @PostMapping("/{courseId}/office-hours/{slotId}/book")
    public Mono<ResponseEntity<OfficeHourAppointmentDto>> bookOfficeHourSlot(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String slotId, @RequestBody BookOfficeHourPayload body) {
        return courseService.bookOfficeHourSlot(jwt, courseId, slotId, body);
    }

    @DeleteMapping("/{courseId}/office-hours/appointments/{appointmentId}")
    public Mono<ResponseEntity<Map<String, Boolean>>> cancelOfficeHourAppointment(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String appointmentId) {
        return courseService.cancelOfficeHourAppointment(jwt, courseId, appointmentId);
    }

    @GetMapping("/{courseId}/reviews")
    public Mono<ResponseEntity<CourseReviewsSummaryDto>> listCourseReviews(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId) {
        return courseService.listCourseReviews(jwt, courseId);
    }

    @PostMapping("/{courseId}/reviews")
    public Mono<ResponseEntity<CourseReviewDto>> upsertCourseReview(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @RequestBody UpsertCourseReviewPayload body) {
        return courseService.upsertCourseReview(jwt, courseId, body);
    }

    @PostMapping("/{courseId}/lessons/{lessonId}/attempts")
    public Mono<ResponseEntity<QuizAttemptDto>> submitQuizAttempt(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String lessonId, @RequestBody SubmitQuizAttemptPayload body) {
        return courseService.submitQuizAttempt(jwt, courseId, lessonId, body);
    }

    @GetMapping("/{courseId}/lessons/{lessonId}/attempts")
    public Mono<ResponseEntity<List<QuizAttemptDto>>> listQuizAttempts(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String lessonId, @RequestParam(defaultValue = "false") boolean allStudents) {
        return courseService.listQuizAttempts(jwt, courseId, lessonId, allStudents);
    }

    @PutMapping("/{courseId}/lessons/{lessonId}/attempts/{attemptId}/grade")
    @PreAuthorize("hasAnyRole('INSTRUCTOR', 'ADMIN', 'ADMINISTRATION')")
    public Mono<ResponseEntity<QuizAttemptDto>> gradeQuizAttempt(@AuthenticationPrincipal Jwt jwt, @PathVariable String courseId,
            @PathVariable String lessonId, @PathVariable String attemptId, @RequestBody GradeQuizAttemptPayload body) {
        return courseService.gradeQuizAttempt(jwt, courseId, lessonId, attemptId, body);
    }
}
