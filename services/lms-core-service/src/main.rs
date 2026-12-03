use lapin::{Channel, Connection, ConnectionProperties};
use sqlx::{FromRow, PgPool, postgres::PgPoolOptions};
use tonic::{Request, Response, Status, transport::Server};
use uuid::Uuid;

mod telemetry;
mod vault;

pub mod binaq {
    pub mod common {
        pub mod v1 {
            tonic::include_proto!("binaq.common.v1");
        }
    }
    pub mod lms {
        pub mod v1 {
            tonic::include_proto!("binaq.lms.v1");
        }
    }
}

use binaq::lms::v1::lms_core_service_server::{LmsCoreService, LmsCoreServiceServer};
use binaq::lms::v1::{
    CourseResponse, EnrollmentSummary, GetCourseRequest, ListEnrollmentsRequest,
    ListEnrollmentsResponse, ProgressResponse, UpdateProgressRequest,
};

use crate::binaq::lms::v1::{
    AddLessonRequest, AddLessonResponse, AttachmentItem, BlogPostItem, BookOfficeHourSlotRequest, CancelOfficeHourAppointmentRequest, CatalogCourseSummary, CourseGradebookResponse, CoursePerformanceItem, CourseReviewItem, CreateBlogPostRequest, CreateCourseRequest, CreateCourseResponse, CreateLessonCommentRequest, CreateOfficeHourSlotRequest, DeleteEntityRequest, EnrollUserRequest, EnrollUserResponse, GetBlogPostBySlugRequest, GetCourseGradebookRequest, GetLearnerPerformanceRequest, GradeQuizAttemptRequest, LearnerPerformanceResponse, Lesson, LessonCommentItem, LessonGradeItem, ListBlogPostsRequest, ListBlogPostsResponse, ListCourseReviewsRequest, ListCourseReviewsResponse, ListLessonCommentsRequest, ListLessonCommentsResponse, ListOfficeHourSlotsRequest, ListOfficeHourSlotsResponse, ListPublishedCoursesRequest, ListPublishedCoursesResponse, ListQuizAttemptsRequest, ListQuizAttemptsResponse, Module, MutateResponse, OfficeHourAppointmentItem, OfficeHourSlotItem, QuizAnswerEntry, QuizAttemptItem, QuizOption, QuizQuestion, StudentGradebookRow, SubmitQuizAttemptRequest, ToggleCommentResolvedRequest, UpdateBlogPostRequest, UpdateCourseRequest, UpdateLessonRequest, UpdateModuleRequest, UpsertCourseReviewRequest,
};

#[derive(FromRow)]
struct EnrollmentRow {
    course_id: Uuid,
    course_title: String,
    status: String,
    pct: f64,
}

#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
struct QuizOptionJson {
    id: String,
    text: String,
    image_url: String,
    is_correct: bool,
}

#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
struct QuizQuestionJson {
    id: String,
    prompt_markdown: String,
    question_type: String,
    image_url: String,
    media_id: String,
    options: Vec<QuizOptionJson>,
    expected_answer: String,
}

#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
struct QuizAnswerJson {
    question_id: String,
    prompt_markdown: String,
    question_type: String,
    #[serde(default)]
    selected_option_ids: Vec<String>,
    #[serde(default)]
    open_answer_text: String,
    #[serde(default)]
    is_correct: bool,
    #[serde(default)]
    points_awarded: f64,
}


pub struct LmsServiceImpl {
    db: PgPool,
    rmq_channel: Channel,
}

#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
struct AttachmentJson {
    name: String,
    file_type: String,
    url: String,
}

#[derive(serde::Serialize)]
struct CoursePublishedPayload {
    tenant_id: Uuid,
    course_id: Uuid,
    title: String,
    summary: Option<String>,
}

#[tonic::async_trait]
impl LmsCoreService for LmsServiceImpl {
    #[tracing::instrument(skip(self, request))]
    async fn list_published_courses(
        &self,
        request: Request<ListPublishedCoursesRequest>,
    ) -> Result<Response<ListPublishedCoursesResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;

             let rows: Vec<(Uuid, String, Option<String>, Uuid, i64, i64, bool, f64, f64, i64)> = sqlx::query_as(
         r#"
         SELECT
             c.id,
             c.title,
             c.description,
             c.instructor_id,
             COUNT(DISTINCT m.id) AS module_count,
             COUNT(DISTINCT l.id) AS lesson_count,
             (e.id IS NOT NULL) AS is_enrolled,
             COALESCE(e.completion_pct::float8, 0.0) AS completion_percentage,
             COALESCE(ROUND(AVG(r.rating)::numeric, 1)::float8, 0.0) AS average_rating,
             COUNT(DISTINCT r.id) AS review_count
         FROM courses c
         LEFT JOIN modules m ON m.course_id = c.id
         LEFT JOIN lessons l ON l.module_id = m.id
         LEFT JOIN enrollments e
             ON e.course_id = c.id AND e.user_id = $2 AND e.tenant_id = $1
         LEFT JOIN course_reviews r
             ON r.course_id = c.id AND r.tenant_id = $1
         WHERE c.tenant_id = $1 AND c.is_published = TRUE
         GROUP BY c.id, c.title, c.description, c.instructor_id, c.created_at, e.id, e.completion_pct
         ORDER BY c.created_at DESC
         "#,
     )
     .bind(tenant_id)
     .bind(user_id)
     .fetch_all(&self.db)
     .await
     .map_err(|e| Status::internal(e.to_string()))?;

     let courses = rows
         .into_iter()
         .map(

             |(id, title, description, instructor_id, mod_cnt, les_cnt, is_enrolled, pct, avg_rating, rev_cnt)| {
                 CatalogCourseSummary {
                     id: id.to_string(),
                     title,
                     description: description.unwrap_or_default(),
                     instructor_id: instructor_id.to_string(),
                     module_count: mod_cnt as i32,
                     lesson_count: les_cnt as i32,
                     is_enrolled,
                     completion_percentage: pct,
                     average_rating: avg_rating,
                     review_count: rev_cnt as i32,
                 }
             },
         )
         .collect();

        Ok(Response::new(ListPublishedCoursesResponse { courses }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn enroll_user(
        &self,
        request: Request<EnrollUserRequest>,
    ) -> Result<Response<EnrollUserResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;

        let enrollment_id: Uuid = sqlx::query_scalar(
            r#"
            INSERT INTO enrollments (id, tenant_id, user_id, course_id, status, completion_pct)
            VALUES ($1, $2, $3, $4, 'ACTIVE', 0.00)
            ON CONFLICT (tenant_id, user_id, course_id)
            DO UPDATE SET status = enrollments.status
            RETURNING id
            "#,
        )
        .bind(Uuid::new_v4())
        .bind(tenant_id)
        .bind(user_id)
        .bind(course_id)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(EnrollUserResponse {
            enrollment_id: enrollment_id.to_string(),
            status: "ACTIVE".to_string(),
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn update_lesson_progress(
        &self,
        request: Request<UpdateProgressRequest>,
    ) -> Result<Response<ProgressResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;
        let lesson_id = Uuid::parse_str(&req.lesson_id)
            .map_err(|_| Status::invalid_argument("Invalid lesson_id"))?;

        // Auto-enroll learner if they mark a lesson complete from the catalog
        let enrollment_id: Uuid = sqlx::query_scalar(
            r#"
            INSERT INTO enrollments (id, tenant_id, user_id, course_id, status, completion_pct)
            VALUES ($1, $2, $3, $4, 'ACTIVE', 0.00)
            ON CONFLICT (tenant_id, user_id, course_id)
            DO UPDATE SET status = enrollments.status
            RETURNING id
            "#,
        )
        .bind(Uuid::new_v4())
        .bind(tenant_id)
        .bind(user_id)
        .bind(course_id)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        sqlx::query(
             r#"
             INSERT INTO lesson_progress (enrollment_id, lesson_id, is_completed, quiz_score, watch_time_seconds, updated_at)
             VALUES ($1, $2, $3, $4, $5, NOW())
             ON CONFLICT (enrollment_id, lesson_id)
             DO UPDATE SET
                 is_completed = CASE WHEN EXCLUDED.is_completed THEN TRUE ELSE lesson_progress.is_completed END,
                 quiz_score = COALESCE(EXCLUDED.quiz_score, lesson_progress.quiz_score),
                 watch_time_seconds = lesson_progress.watch_time_seconds + EXCLUDED.watch_time_seconds,
                 updated_at = NOW()
             "#,
         )
         .bind(enrollment_id)
         .bind(lesson_id)
         .bind(req.completed)
         .bind(req.quiz_score)
         .bind(req.watch_time_seconds.max(0))
         .execute(&self.db)
         .await
         .map_err(|e| Status::internal(e.to_string()))?;

        let (total_lessons, completed_lessons): (i64, i64) = sqlx::query_as(
            r#"
            SELECT
                COUNT(l.id) AS total_lessons,
                COUNT(lp.lesson_id) FILTER (WHERE lp.is_completed = TRUE) AS completed_lessons
            FROM modules m
            JOIN lessons l ON l.module_id = m.id
            LEFT JOIN lesson_progress lp
                ON lp.lesson_id = l.id AND lp.enrollment_id = $2
            WHERE m.course_id = $1
            "#,
        )
        .bind(course_id)
        .bind(enrollment_id)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let pct = if total_lessons > 0 {
            (completed_lessons as f64 / total_lessons as f64) * 100.0
        } else {
            0.0
        };
        let status = if pct >= 100.0 && total_lessons > 0 {
            "COMPLETED"
        } else {
            "ACTIVE"
        };

        sqlx::query(
            r#"
            UPDATE enrollments
            SET completion_pct = ROUND($1::numeric, 2),
                status = $2,
                completed_at = CASE WHEN $2 = 'COMPLETED' THEN NOW() ELSE NULL END
            WHERE id = $3
            "#,
        )
        .bind(pct)
        .bind(status)
        .bind(enrollment_id)
        .execute(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(ProgressResponse {
            success: true,
            updated_course_percentage: pct,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn list_user_enrollments(
        &self,
        request: Request<ListEnrollmentsRequest>,
    ) -> Result<Response<ListEnrollmentsResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;

        let rows = sqlx::query_as::<_, EnrollmentRow>(
            r#"
            SELECT e.course_id, c.title AS course_title, e.status, e.completion_pct::float8 AS pct
            FROM enrollments e
            JOIN courses c ON e.course_id = c.id
            WHERE e.tenant_id = $1 AND e.user_id = $2
            "#,
        )
        .bind(tenant_id)
        .bind(user_id)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let enrollments: Vec<EnrollmentSummary> = rows
            .into_iter()
            .map(|r| EnrollmentSummary {
                course_id: r.course_id.to_string(),
                course_title: r.course_title,
                completion_percentage: r.pct,
                status: r.status,
                due_date_iso: String::new(),
            })
            .collect();

        let total = enrollments.len() as i32;
        Ok(Response::new(ListEnrollmentsResponse {
            enrollments,
            total_count: total,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn create_course(
        &self,
        request: Request<CreateCourseRequest>,
    ) -> Result<Response<CreateCourseResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;

        if req.title.trim().is_empty() {
            return Err(Status::invalid_argument("Course title is required"));
        }

        let course_id = Uuid::new_v4();
        let summary = if req.description.trim().is_empty() {
            None
        } else {
            Some(req.description.trim().to_string())
        };

        sqlx::query(
            r#"
            INSERT INTO courses (id, tenant_id, title, description, status, instructor_id, is_published)
            VALUES ($1, $2, $3, $4, 'PUBLISHED', $5, TRUE)
            "#,
        )
        .bind(course_id)
        .bind(tenant_id)
        .bind(req.title.trim())
        .bind(&summary)
        .bind(user_id)
        .execute(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        if req.auto_enroll_creator {
            let _ = sqlx::query(
                r#"
                INSERT INTO enrollments (id, tenant_id, user_id, course_id, status, completion_pct)
                VALUES ($1, $2, $3, $4, 'ACTIVE', 0.00)
                ON CONFLICT (tenant_id, user_id, course_id) DO NOTHING
                "#,
            )
            .bind(Uuid::new_v4())
            .bind(tenant_id)
            .bind(user_id)
            .bind(course_id)
            .execute(&self.db)
            .await;
        }

        let payload = serde_json::to_vec(&CoursePublishedPayload {
            tenant_id,
            course_id,
            title: req.title.trim().to_string(),
            summary,
        })
        .unwrap_or_default();

        let _ = self
            .rmq_channel
            .basic_publish(
                "binaq.events".into(),
                "course.published".into(),
                lapin::options::BasicPublishOptions::default(),
                &payload,
                lapin::BasicProperties::default().with_content_type("application/json".into()),
            )
            .await;

        Ok(Response::new(CreateCourseResponse {
            course_id: course_id.to_string(),
            status: "PUBLISHED".to_string(),
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn add_lesson(
        &self,
        request: Request<AddLessonRequest>,
    ) -> Result<Response<AddLessonResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let _ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;

        if req.title.trim().is_empty() {
            return Err(Status::invalid_argument("Lesson title is required"));
        }

        let module_title = if req.module_title.trim().is_empty() {
            "Module 1: Core Concepts".to_string()
        } else {
            req.module_title.trim().to_string()
        };

        // Find existing module by title in this course or create a new one
        let existing_module_id: Option<Uuid> = sqlx::query_scalar(
            "SELECT id FROM modules WHERE course_id = $1 AND LOWER(title) = LOWER($2) LIMIT 1",
        )
        .bind(course_id)
        .bind(&module_title)
        .fetch_optional(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let module_id = match existing_module_id {
            Some(id) => id,
            None => {
                let next_mod_idx: i32 = sqlx::query_scalar(
                    "SELECT COALESCE(MAX(order_index) + 1, 0) FROM modules WHERE course_id = $1",
                )
                .bind(course_id)
                .fetch_one(&self.db)
                .await
                .map_err(|e| Status::internal(e.to_string()))?;

                let new_mod_id = Uuid::new_v4();
                sqlx::query(
                    "INSERT INTO modules (id, course_id, title, order_index) VALUES ($1, $2, $3, $4)",
                )
                .bind(new_mod_id)
                .bind(course_id)
                .bind(&module_title)
                .bind(next_mod_idx)
                .execute(&self.db)
                .await
                .map_err(|e| Status::internal(e.to_string()))?;
                new_mod_id
            }
        };

        let next_lesson_idx: i32 = sqlx::query_scalar(
            "SELECT COALESCE(MAX(order_index) + 1, 0) FROM lessons WHERE module_id = $1",
        )
        .bind(module_id)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let media_uuid = if req.media_id.trim().is_empty() {
            None
        } else {
            Some(
                Uuid::parse_str(req.media_id.trim())
                    .map_err(|_| Status::invalid_argument("Invalid media_id UUID"))?,
            )
        };

        let content_type = if !req.content_type.trim().is_empty() {
            req.content_type.trim().to_uppercase()
        } else if !req.quiz_questions.is_empty() {
            "QUIZ".to_string()
        } else if media_uuid.is_some() {
            "VIDEO".to_string()
        } else {
            "ARTICLE".to_string()
        };

        let quiz_vec: Vec<QuizQuestionJson> = req
            .quiz_questions
            .into_iter()
            .map(|q| QuizQuestionJson {
                id: q.id,
                prompt_markdown: q.prompt_markdown,
                question_type: q.question_type,
                image_url: q.image_url,
                media_id: q.media_id,
                options: q
                    .options
                    .into_iter()
                    .map(|o| QuizOptionJson {
                        id: o.id,
                        text: o.text,
                        image_url: o.image_url,
                        is_correct: o.is_correct,
                    })
                    .collect(),
                expected_answer: q.expected_answer,
            })
            .collect();
        let quiz_json =
            serde_json::to_value(&quiz_vec).map_err(|e| Status::internal(e.to_string()))?;

        let attachments_vec: Vec<AttachmentJson> = req
            .attachments
            .into_iter()
            .map(|a| AttachmentJson {
                name: a.name,
                file_type: a.file_type,
                url: a.url,
            })
            .collect();
        let attachments_json =
            serde_json::to_value(&attachments_vec).map_err(|e| Status::internal(e.to_string()))?;

        let lesson_id = Uuid::new_v4();
        sqlx::query(
            r#"
            INSERT INTO lessons (id, module_id, title, content_type, media_id, order_index, content_markdown, attachments, quiz_data)
            VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
            "#,
        )
        .bind(lesson_id)
        .bind(module_id)
        .bind(req.title.trim())
        .bind(content_type)
        .bind(media_uuid)
        .bind(next_lesson_idx)
        .bind(req.content_markdown)
        .bind(attachments_json)
        .bind(quiz_json)
        .execute(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(AddLessonResponse {
            module_id: module_id.to_string(),
            lesson_id: lesson_id.to_string(),
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn get_course_details(
        &self,
        request: Request<GetCourseRequest>,
    ) -> Result<Response<CourseResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;

        let course_row: Option<(String, Option<String>, Uuid)> = sqlx::query_as(
            "SELECT title, description, instructor_id FROM courses WHERE id = $1 AND tenant_id = $2",
        )
        .bind(course_id)
        .bind(tenant_id)
        .fetch_optional(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let (title, description, instructor_id) =
            course_row.ok_or_else(|| Status::not_found("Course not found"))?;

        let module_rows: Vec<(Uuid, String, i32)> = sqlx::query_as(
            "SELECT id, title, order_index FROM modules WHERE course_id = $1 ORDER BY order_index ASC",
        )
        .bind(course_id)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let mut modules = Vec::with_capacity(module_rows.len());

        for (mod_id, mod_title, mod_order) in module_rows {
            let lesson_rows: Vec<(
                Uuid,
                String,
                String,
                Option<Uuid>,
                i32,
                String,
                serde_json::Value,
                bool,
                serde_json::Value,
                Option<f64>,
            )> = sqlx::query_as(
                r#"
                SELECT
                    l.id,
                    l.title,
                    l.content_type,
                    l.media_id,
                    l.order_index,
                    l.content_markdown,
                    l.attachments,
                    COALESCE(lp.is_completed, FALSE) AS is_completed,
                    l.quiz_data,
                    lp.quiz_score::float8
                FROM lessons l
                LEFT JOIN enrollments e
                    ON e.course_id = $2 AND e.user_id = $3 AND e.tenant_id = $4
                LEFT JOIN lesson_progress lp
                    ON lp.enrollment_id = e.id AND lp.lesson_id = l.id
                WHERE l.module_id = $1
                ORDER BY l.order_index ASC
                "#,
            )
            .bind(mod_id)
            .bind(course_id)
            .bind(user_id)
            .bind(tenant_id)
            .fetch_all(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

            let mut lessons = Vec::with_capacity(lesson_rows.len());
            for (
                l_id,
                l_title,
                l_type,
                l_media,
                l_order,
                l_md,
                l_att_val,
                l_done,
                l_quiz_val,
                l_quiz_score,
            ) in lesson_rows
            {
                let parsed_atts: Vec<AttachmentJson> =
                    serde_json::from_value(l_att_val).unwrap_or_default();
                let proto_atts = parsed_atts
                    .into_iter()
                    .map(|a| AttachmentItem {
                        name: a.name,
                        file_type: a.file_type,
                        url: a.url,
                    })
                    .collect();

                let parsed_quiz: Vec<QuizQuestionJson> =
                    serde_json::from_value(l_quiz_val).unwrap_or_default();
                let proto_quiz = parsed_quiz
                    .into_iter()
                    .map(|q| QuizQuestion {
                        id: q.id,
                        prompt_markdown: q.prompt_markdown,
                        question_type: q.question_type,
                        image_url: q.image_url,
                        media_id: q.media_id,
                        options: q
                            .options
                            .into_iter()
                            .map(|o| QuizOption {
                                id: o.id,
                                text: o.text,
                                image_url: o.image_url,
                                is_correct: o.is_correct,
                            })
                            .collect(),
                        expected_answer: q.expected_answer,
                    })
                    .collect();

                lessons.push(Lesson {
                    id: l_id.to_string(),
                    title: l_title,
                    content_type: l_type,
                    media_id: l_media.map(|u| u.to_string()).unwrap_or_default(),
                    order_index: l_order,
                    is_completed: l_done,
                    content_markdown: l_md,
                    attachments: proto_atts,
                    quiz_questions: proto_quiz,
                    quiz_score: l_quiz_score,
                });
            }

            modules.push(Module {
                id: mod_id.to_string(),
                title: mod_title,
                order_index: mod_order,
                lessons,
            });
        }

        Ok(Response::new(CourseResponse {
            id: course_id.to_string(),
            title,
            description: description.unwrap_or_default(),
            instructor_id: instructor_id.to_string(),
            modules,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn update_course(
        &self,
        request: Request<UpdateCourseRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;
        sqlx::query(
            "UPDATE courses SET title = $1, description = $2, updated_at = NOW() WHERE id = $3",
        )
        .bind(req.title.trim())
        .bind(req.description.trim())
        .bind(course_id)
        .execute(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;
        Ok(Response::new(MutateResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn delete_course(
        &self,
        request: Request<DeleteEntityRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let course_id =
            Uuid::parse_str(&req.id).map_err(|_| Status::invalid_argument("Invalid course_id"))?;
        sqlx::query("DELETE FROM courses WHERE id = $1")
            .bind(course_id)
            .execute(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;
        Ok(Response::new(MutateResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn update_module(
        &self,
        request: Request<UpdateModuleRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let module_id = Uuid::parse_str(&req.module_id)
            .map_err(|_| Status::invalid_argument("Invalid module_id"))?;
        sqlx::query("UPDATE modules SET title = $1 WHERE id = $2")
            .bind(req.title.trim())
            .bind(module_id)
            .execute(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;
        Ok(Response::new(MutateResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn delete_module(
        &self,
        request: Request<DeleteEntityRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let module_id =
            Uuid::parse_str(&req.id).map_err(|_| Status::invalid_argument("Invalid module_id"))?;
        sqlx::query("DELETE FROM modules WHERE id = $1")
            .bind(module_id)
            .execute(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;
        Ok(Response::new(MutateResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn delete_lesson(
        &self,
        request: Request<DeleteEntityRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let lesson_id =
            Uuid::parse_str(&req.id).map_err(|_| Status::invalid_argument("Invalid lesson_id"))?;
        sqlx::query("DELETE FROM lessons WHERE id = $1")
            .bind(lesson_id)
            .execute(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;
        Ok(Response::new(MutateResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn update_lesson(
        &self,
        request: Request<UpdateLessonRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let _ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let lesson_id = Uuid::parse_str(&req.lesson_id)
            .map_err(|_| Status::invalid_argument("Invalid lesson_id"))?;

        if req.title.trim().is_empty() {
            return Err(Status::invalid_argument("Lesson title is required"));
        }

        let media_uuid = if req.media_id.trim().is_empty() {
            None
        } else {
            Some(
                Uuid::parse_str(req.media_id.trim())
                    .map_err(|_| Status::invalid_argument("Invalid media_id UUID"))?,
            )
        };

        let content_type = if !req.content_type.trim().is_empty() {
            req.content_type.trim().to_uppercase()
        } else if !req.quiz_questions.is_empty() {
            "QUIZ".to_string()
        } else if media_uuid.is_some() {
            "VIDEO".to_string()
        } else {
            "ARTICLE".to_string()
        };

        let attachments_vec: Vec<AttachmentJson> = req
            .attachments
            .into_iter()
            .map(|a| AttachmentJson {
                name: a.name,
                file_type: a.file_type,
                url: a.url,
            })
            .collect();
        let attachments_json = serde_json::to_value(&attachments_vec)
            .map_err(|e| Status::internal(e.to_string()))?;

        let quiz_vec: Vec<QuizQuestionJson> = req
            .quiz_questions
            .into_iter()
            .map(|q| QuizQuestionJson {
                id: q.id,
                prompt_markdown: q.prompt_markdown,
                question_type: q.question_type,
                image_url: q.image_url,
                media_id: q.media_id,
                options: q
                    .options
                    .into_iter()
                    .map(|o| QuizOptionJson {
                        id: o.id,
                        text: o.text,
                        image_url: o.image_url,
                        is_correct: o.is_correct,
                    })
                    .collect(),
                expected_answer: q.expected_answer,
            })
            .collect();
        let quiz_json = serde_json::to_value(&quiz_vec)
            .map_err(|e| Status::internal(e.to_string()))?;

        sqlx::query(
            r#"
            UPDATE lessons
            SET title = $1,
                content_type = $2,
                media_id = $3,
                content_markdown = $4,
                attachments = $5,
                quiz_data = $6
            WHERE id = $7
            "#,
        )
        .bind(req.title.trim())
        .bind(content_type)
        .bind(media_uuid)
        .bind(req.content_markdown)
        .bind(attachments_json)
        .bind(quiz_json)
        .bind(lesson_id)
        .execute(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(MutateResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn get_course_gradebook(
        &self,
        request: Request<GetCourseGradebookRequest>,
    ) -> Result<Response<CourseGradebookResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;

        let course_title: String = sqlx::query_scalar(
            "SELECT title FROM courses WHERE id = $1 AND tenant_id = $2",
        )
        .bind(course_id)
        .bind(tenant_id)
        .fetch_optional(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?
        .ok_or_else(|| Status::not_found("Course not found"))?;

        // Fetch ordered lessons in this course
        let lessons = sqlx::query_as::<_, (Uuid, String, String)>(
            r#"
            SELECT l.id, l.title, l.content_type
            FROM lessons l
            JOIN modules m ON l.module_id = m.id
            WHERE m.course_id = $1
            ORDER BY m.order_index ASC, l.order_index ASC
            "#,
        )
        .bind(course_id)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let total_lessons = lessons.len() as i32;

        // Fetch all enrollments for this course
        let enrollments = sqlx::query_as::<_, (Uuid, Uuid, String, f64, String, Option<String>)>(
            r#"
            SELECT
                id,
                user_id,
                status,
                completion_pct::float8,
                to_char(enrolled_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(completed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            FROM enrollments
            WHERE course_id = $1 AND tenant_id = $2
            ORDER BY enrolled_at DESC
            "#,
        )
        .bind(course_id)
        .bind(tenant_id)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let mut student_rows = Vec::with_capacity(enrollments.len());
        let mut completion_sum = 0.0_f64;
        let mut all_quiz_scores = Vec::new();

        for (enrollment_id, user_id, status, completion_pct, enrolled_at, completed_at) in enrollments {
            completion_sum += completion_pct;

            let progress_rows = sqlx::query_as::<_, (Uuid, bool, Option<f64>, i32)>(
                r#"
                SELECT lesson_id, is_completed, quiz_score, watch_time_seconds
                FROM lesson_progress
                WHERE enrollment_id = $1
                "#,
            )
            .bind(enrollment_id)
            .fetch_all(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

            let mut progress_map = std::collections::HashMap::new();
            for (lid, completed, score, watch_sec) in progress_rows {
                progress_map.insert(lid, (completed, score, watch_sec));
            }

            let mut lesson_grades = Vec::with_capacity(lessons.len());
            let mut completed_count = 0_i32;
            let mut total_watch_sec = 0_i32;
            let mut student_quiz_scores = Vec::new();

            for (lid, ltitle, ltype) in &lessons {
                let (is_completed, quiz_score, watch_sec) = progress_map
                    .get(lid)
                    .cloned()
                    .unwrap_or((false, None, 0));

                if is_completed {
                    completed_count += 1;
                }
                total_watch_sec += watch_sec;
                if let Some(s) = quiz_score {
                    student_quiz_scores.push(s);
                    all_quiz_scores.push(s);
                }

                lesson_grades.push(LessonGradeItem {
                    lesson_id: lid.to_string(),
                    lesson_title: ltitle.clone(),
                    content_type: ltype.clone(),
                    is_completed,
                    quiz_score,
                    watch_time_seconds: watch_sec,
                });
            }

            let avg_student_quiz = if student_quiz_scores.is_empty() {
                None
            } else {
                let sum: f64 = student_quiz_scores.iter().sum();
                Some((sum / student_quiz_scores.len() as f64 * 10.0).round() / 10.0)
            };

            student_rows.push(StudentGradebookRow {
                user_id: user_id.to_string(),
                status,
                completion_pct,
                completed_lessons: completed_count,
                total_lessons,
                average_quiz_score: avg_student_quiz,
                total_watch_time_seconds: total_watch_sec,
                enrolled_at,
                completed_at: completed_at.unwrap_or_default(),
                lesson_grades,
            });
        }

        let total_enrolled = student_rows.len() as i32;
        let average_completion_pct = if total_enrolled == 0 {
            0.0
        } else {
            (completion_sum / total_enrolled as f64 * 10.0).round() / 10.0
        };
        let average_quiz_score = if all_quiz_scores.is_empty() {
            None
        } else {
            let sum: f64 = all_quiz_scores.iter().sum();
            Some((sum / all_quiz_scores.len() as f64 * 10.0).round() / 10.0)
        };

        Ok(Response::new(CourseGradebookResponse {
            course_id: course_id.to_string(),
            course_title,
            total_enrolled,
            average_completion_pct,
            average_quiz_score,
            students: student_rows,
        }))
    }

        #[tracing::instrument(skip(self, request))]
    async fn list_lesson_comments(
        &self,
        request: Request<ListLessonCommentsRequest>,
    ) -> Result<Response<ListLessonCommentsResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let lesson_id = Uuid::parse_str(&req.lesson_id)
            .map_err(|_| Status::invalid_argument("Invalid lesson_id"))?;

        let rows = sqlx::query_as::<_, (Uuid, Option<Uuid>, Uuid, String, String, String, bool, String)>(
            r#"
            SELECT
                id,
                parent_id,
                user_id,
                author_name,
                author_role,
                body,
                is_resolved,
                to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            FROM lesson_comments
            WHERE lesson_id = $1 AND tenant_id = $2
            ORDER BY created_at ASC
            "#,
        )
        .bind(lesson_id)
        .bind(tenant_id)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let comments = rows
            .into_iter()
            .map(|(id, parent_id, user_id, author_name, author_role, body, is_resolved, created_at)| {
                LessonCommentItem {
                    id: id.to_string(),
                    lesson_id: lesson_id.to_string(),
                    parent_id: parent_id.map(|p| p.to_string()).unwrap_or_default(),
                    user_id: user_id.to_string(),
                    author_name,
                    author_role,
                    body,
                    is_resolved,
                    created_at,
                }
            })
            .collect();

        Ok(Response::new(ListLessonCommentsResponse { comments }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn create_lesson_comment(
        &self,
        request: Request<CreateLessonCommentRequest>,
    ) -> Result<Response<LessonCommentItem>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let lesson_id = Uuid::parse_str(&req.lesson_id)
            .map_err(|_| Status::invalid_argument("Invalid lesson_id"))?;

        let parent_uuid = if req.parent_id.trim().is_empty() {
            None
        } else {
            Some(
                Uuid::parse_str(req.parent_id.trim())
                    .map_err(|_| Status::invalid_argument("Invalid parent_id"))?,
            )
        };

        if req.body.trim().is_empty() {
            return Err(Status::invalid_argument("Comment body is required"));
        }

        let new_id = Uuid::new_v4();
        let author_name = if req.author_name.trim().is_empty() {
            "Learner".to_string()
        } else {
            req.author_name.trim().to_string()
        };
        let author_role = if req.author_role.trim().is_empty() {
            "STUDENT".to_string()
        } else {
            req.author_role.trim().to_uppercase()
        };

        let created_at: String = sqlx::query_scalar(
            r#"
            INSERT INTO lesson_comments (id, tenant_id, lesson_id, parent_id, user_id, author_name, author_role, body)
            VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
            RETURNING to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            "#,
        )
        .bind(new_id)
        .bind(tenant_id)
        .bind(lesson_id)
        .bind(parent_uuid)
        .bind(user_id)
        .bind(&author_name)
        .bind(&author_role)
        .bind(req.body.trim())
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(LessonCommentItem {
            id: new_id.to_string(),
            lesson_id: lesson_id.to_string(),
            parent_id: parent_uuid.map(|p| p.to_string()).unwrap_or_default(),
            user_id: user_id.to_string(),
            author_name,
            author_role,
            body: req.body.trim().to_string(),
            is_resolved: false,
            created_at,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn toggle_comment_resolved(
        &self,
        request: Request<ToggleCommentResolvedRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let _ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let comment_id = Uuid::parse_str(&req.comment_id)
            .map_err(|_| Status::invalid_argument("Invalid comment_id"))?;

        sqlx::query("UPDATE lesson_comments SET is_resolved = $1 WHERE id = $2")
            .bind(req.is_resolved)
            .bind(comment_id)
            .execute(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(MutateResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn delete_lesson_comment(
        &self,
        request: Request<DeleteEntityRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let _ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let comment_id = Uuid::parse_str(&req.id)
            .map_err(|_| Status::invalid_argument("Invalid comment_id"))?;

        sqlx::query("DELETE FROM lesson_comments WHERE id = $1")
            .bind(comment_id)
            .execute(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(MutateResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn get_learner_performance(
        &self,
        request: Request<GetLearnerPerformanceRequest>,
    ) -> Result<Response<LearnerPerformanceResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;

        let enrollments = sqlx::query_as::<_, (Uuid, Uuid, String, String, f64, String, Option<String>)>(
            r#"
            SELECT
                e.id,
                e.course_id,
                c.title,
                e.status,
                e.completion_pct::float8,
                to_char(e.enrolled_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(e.completed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            FROM enrollments e
            JOIN courses c ON e.course_id = c.id
            WHERE e.tenant_id = $1 AND e.user_id = $2
            ORDER BY e.enrolled_at DESC
            "#,
        )
        .bind(tenant_id)
        .bind(user_id)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let mut course_items = Vec::with_capacity(enrollments.len());
        let mut completed_courses = 0_i32;
        let mut completion_sum = 0.0_f64;
        let mut all_quiz_scores = Vec::new();
        let mut total_watch_seconds = 0_i32;

        for (enrollment_id, course_id, course_title, status, completion_pct, enrolled_at, completed_at) in enrollments {
            if completion_pct >= 100.0 || status == "COMPLETED" {
                completed_courses += 1;
            }
            completion_sum += completion_pct;

            let total_lessons: i64 = sqlx::query_scalar(
                r#"
                SELECT COUNT(l.id)
                FROM lessons l
                JOIN modules m ON l.module_id = m.id
                WHERE m.course_id = $1
                "#,
            )
            .bind(course_id)
            .fetch_one(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

            let progress_rows = sqlx::query_as::<_, (bool, Option<f64>, i32)>(
                r#"
                SELECT is_completed, quiz_score, watch_time_seconds
                FROM lesson_progress
                WHERE enrollment_id = $1
                "#,
            )
            .bind(enrollment_id)
            .fetch_all(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

            let mut completed_lessons = 0_i32;
            let mut course_watch_sec = 0_i32;
            let mut course_quiz_scores = Vec::new();

            for (is_done, q_score, watch_sec) in progress_rows {
                if is_done {
                    completed_lessons += 1;
                }
                course_watch_sec += watch_sec;
                if let Some(s) = q_score {
                    course_quiz_scores.push(s);
                    all_quiz_scores.push(s);
                }
            }

            total_watch_seconds += course_watch_sec;

            let avg_course_quiz = if course_quiz_scores.is_empty() {
                None
            } else {
                let sum: f64 = course_quiz_scores.iter().sum();
                Some((sum / course_quiz_scores.len() as f64 * 10.0).round() / 10.0)
            };

            course_items.push(CoursePerformanceItem {
                course_id: course_id.to_string(),
                course_title,
                status,
                completion_pct,
                completed_lessons,
                total_lessons: total_lessons as i32,
                average_quiz_score: avg_course_quiz,
                watch_time_seconds: course_watch_sec,
                enrolled_at,
                completed_at: completed_at.unwrap_or_default(),
            });
        }

        let total_enrolled_courses = course_items.len() as i32;
        let overall_completion_pct = if total_enrolled_courses == 0 {
            0.0
        } else {
            (completion_sum / total_enrolled_courses as f64 * 10.0).round() / 10.0
        };

        let total_quizzes_taken = all_quiz_scores.len() as i32;
        let overall_quiz_average = if all_quiz_scores.is_empty() {
            None
        } else {
            let sum: f64 = all_quiz_scores.iter().sum();
            Some((sum / all_quiz_scores.len() as f64 * 10.0).round() / 10.0)
        };

        Ok(Response::new(LearnerPerformanceResponse {
            total_enrolled_courses,
            completed_courses,
            overall_completion_pct,
            overall_quiz_average,
            total_watch_time_seconds: total_watch_seconds,
            total_quizzes_taken,
            courses: course_items,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn create_office_hour_slot(
        &self,
        request: Request<CreateOfficeHourSlotRequest>,
    ) -> Result<Response<OfficeHourSlotItem>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let instructor_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;

        let starts_at = chrono::DateTime::parse_from_rfc3339(req.starts_at_iso.trim())
            .map_err(|_| Status::invalid_argument("starts_at_iso must be valid RFC-3339 timestamp"))?
            .with_timezone(&chrono::Utc);
        let ends_at = chrono::DateTime::parse_from_rfc3339(req.ends_at_iso.trim())
            .map_err(|_| Status::invalid_argument("ends_at_iso must be valid RFC-3339 timestamp"))?
            .with_timezone(&chrono::Utc);

        if ends_at <= starts_at {
            return Err(Status::invalid_argument("ends_at must be after starts_at"));
        }

        let slot_id = Uuid::new_v4();
        let instructor_name = if req.instructor_name.trim().is_empty() {
            "Instructor".to_string()
        } else {
            req.instructor_name.trim().to_string()
        };

        let (starts_str, ends_str): (String, String) = sqlx::query_as(
            r#"
            INSERT INTO office_hour_slots (id, tenant_id, course_id, instructor_id, instructor_name, starts_at, ends_at, notes)
            VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
            RETURNING
                to_char(starts_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(ends_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            "#,
        )
        .bind(slot_id)
        .bind(tenant_id)
        .bind(course_id)
        .bind(instructor_id)
        .bind(&instructor_name)
        .bind(starts_at)
        .bind(ends_at)
        .bind(req.notes.trim())
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(OfficeHourSlotItem {
            id: slot_id.to_string(),
            course_id: course_id.to_string(),
            instructor_id: instructor_id.to_string(),
            instructor_name,
            starts_at: starts_str,
            ends_at: ends_str,
            notes: req.notes.trim().to_string(),
            is_booked: false,
            appointment: None,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn list_office_hour_slots(
        &self,
        request: Request<ListOfficeHourSlotsRequest>,
    ) -> Result<Response<ListOfficeHourSlotsResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;

        let rows = sqlx::query_as::<
            _,
            (
                Uuid,
                Uuid,
                String,
                String,
                String,
                String,
                Option<Uuid>,
                Option<Uuid>,
                Option<String>,
                Option<String>,
                Option<String>,
                Option<String>,
                Option<String>,
                Option<String>,
            ),
        >(
            r#"
            SELECT
                s.id,
                s.instructor_id,
                s.instructor_name,
                to_char(s.starts_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(s.ends_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                s.notes,
                a.id,
                a.student_id,
                a.student_name,
                a.student_email,
                a.agenda,
                a.room_id,
                a.status,
                to_char(a.booked_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            FROM office_hour_slots s
            LEFT JOIN office_hour_appointments a
                ON a.slot_id = s.id AND a.status = 'BOOKED'
            WHERE s.tenant_id = $1
              AND s.course_id = $2
              AND s.ends_at >= NOW() - INTERVAL '1 hour'
            ORDER BY s.starts_at ASC
            "#,
        )
        .bind(tenant_id)
        .bind(course_id)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let slots = rows
            .into_iter()
            .map(
                |(
                    slot_id,
                    instructor_id,
                    instructor_name,
                    starts_at,
                    ends_at,
                    notes,
                    appt_id,
                    student_id,
                    student_name,
                    student_email,
                    agenda,
                    room_id,
                    appt_status,
                    booked_at,
                )| {
                    let is_booked = appt_id.is_some();
                    let appointment = appt_id.map(|aid| OfficeHourAppointmentItem {
                        id: aid.to_string(),
                        slot_id: slot_id.to_string(),
                        student_id: student_id.map(|u| u.to_string()).unwrap_or_default(),
                        student_name: student_name.unwrap_or_default(),
                        student_email: student_email.unwrap_or_default(),
                        agenda: agenda.unwrap_or_default(),
                        room_id: room_id.unwrap_or_default(),
                        status: appt_status.unwrap_or_else(|| "BOOKED".to_string()),
                        booked_at: booked_at.unwrap_or_default(),
                    });

                    OfficeHourSlotItem {
                        id: slot_id.to_string(),
                        course_id: course_id.to_string(),
                        instructor_id: instructor_id.to_string(),
                        instructor_name,
                        starts_at,
                        ends_at,
                        notes,
                        is_booked,
                        appointment,
                    }
                },
            )
            .collect();

        Ok(Response::new(ListOfficeHourSlotsResponse { slots }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn delete_office_hour_slot(
        &self,
        request: Request<DeleteEntityRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let slot_id = Uuid::parse_str(&req.id)
            .map_err(|_| Status::invalid_argument("Invalid slot_id"))?;

        sqlx::query("DELETE FROM office_hour_slots WHERE id = $1 AND tenant_id = $2")
            .bind(slot_id)
            .bind(tenant_id)
            .execute(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(MutateResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn book_office_hour_slot(
        &self,
        request: Request<BookOfficeHourSlotRequest>,
    ) -> Result<Response<OfficeHourAppointmentItem>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let student_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let slot_id = Uuid::parse_str(&req.slot_id)
            .map_err(|_| Status::invalid_argument("Invalid slot_id"))?;

        // Verify slot exists and belongs to this tenant
        let exists: bool = sqlx::query_scalar(
            "SELECT EXISTS(SELECT 1 FROM office_hour_slots WHERE id = $1 AND tenant_id = $2)",
        )
        .bind(slot_id)
        .bind(tenant_id)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        if !exists {
            return Err(Status::not_found("Office hour slot not found"));
        }

        let appt_id = Uuid::new_v4();
        let room_id = format!("office-{}", appt_id);
        let student_name = if req.student_name.trim().is_empty() {
            "Learner".to_string()
        } else {
            req.student_name.trim().to_string()
        };

                let insert_res = sqlx::query_scalar::<_, String>(
            r#"
            INSERT INTO office_hour_appointments
                (id, tenant_id, slot_id, student_id, student_name, student_email, agenda, room_id, status)
            VALUES ($1, $2, $3, $4, $5, $6, $7, $8, 'BOOKED')
            RETURNING to_char(booked_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            "#,
        )
        .bind(appt_id)
        .bind(tenant_id)
        .bind(slot_id)
        .bind(student_id)
        .bind(&student_name)
        .bind(req.student_email.trim())
        .bind(req.agenda.trim())
        .bind(&room_id)
        .fetch_one(&self.db)
        .await;

        let booked_at = match insert_res {
            Ok(ts) => ts,
            Err(sqlx::Error::Database(db_err)) if db_err.is_unique_violation() => {
                return Err(Status::already_exists(
                    "This office hour slot has already been booked",
                ));
            }
            Err(e) => return Err(Status::internal(e.to_string())),
        };

        Ok(Response::new(OfficeHourAppointmentItem {
            id: appt_id.to_string(),
            slot_id: slot_id.to_string(),
            student_id: student_id.to_string(),
            student_name,
            student_email: req.student_email.trim().to_string(),
            agenda: req.agenda.trim().to_string(),
            room_id,
            status: "BOOKED".to_string(),
            booked_at,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn cancel_office_hour_appointment(
        &self,
        request: Request<CancelOfficeHourAppointmentRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let appt_id = Uuid::parse_str(&req.appointment_id)
            .map_err(|_| Status::invalid_argument("Invalid appointment_id"))?;

        sqlx::query(
            r#"
            UPDATE office_hour_appointments
            SET status = 'CANCELLED', cancelled_at = NOW()
            WHERE id = $1 AND tenant_id = $2 AND status = 'BOOKED'
            "#,
        )
        .bind(appt_id)
        .bind(tenant_id)
        .execute(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(MutateResponse { success: true }))
    }

        #[tracing::instrument(skip(self, request))]
    async fn list_blog_posts(
        &self,
        request: Request<ListBlogPostsRequest>,
    ) -> Result<Response<ListBlogPostsResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let tag_filter = req.tag_filter.trim().to_string();

        let rows = sqlx::query_as::<
            _,
            (
                Uuid,
                String,
                String,
                String,
                String,
                String,
                String,
                String,
                serde_json::Value,
                Vec<String>,
                Uuid,
                String,
                bool,
                i32,
                String,
                String,
            ),
        >(
            r#"
            SELECT
                id,
                slug,
                title,
                summary,
                content_markdown,
                cover_image_url,
                video_media_id,
                video_url,
                attachments,
                tags,
                author_id,
                author_name,
                is_published,
                reading_time_minutes,
                to_char(published_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            FROM blog_posts
            WHERE tenant_id = $1
              AND ($2::BOOL = TRUE OR is_published = TRUE)
              AND ($3 = '' OR $3 = ANY(tags))
            ORDER BY published_at DESC
            LIMIT 100
            "#,
        )
        .bind(tenant_id)
        .bind(req.include_drafts)
        .bind(&tag_filter)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let posts = rows
            .into_iter()
            .map(|r| {
                let attachments: Vec<AttachmentItem> = serde_json::from_value::<
                    Vec<serde_json::Value>,
                >(r.8)
                .unwrap_or_default()
                .into_iter()
                .map(|v| AttachmentItem {
                    name: v["name"].as_str().unwrap_or("attachment").to_string(),
                    file_type: v["fileType"]
                        .as_str()
                        .or_else(|| v["file_type"].as_str())
                        .unwrap_or("OTHER")
                        .to_string(),
                    url: v["url"].as_str().unwrap_or("").to_string(),
                })
                .collect();

                BlogPostItem {
                    id: r.0.to_string(),
                    slug: r.1,
                    title: r.2,
                    summary: r.3,
                    content_markdown: r.4,
                    cover_image_url: r.5,
                    video_media_id: r.6,
                    video_url: r.7,
                    attachments,
                    tags: r.9,
                    author_id: r.10.to_string(),
                    author_name: r.11,
                    is_published: r.12,
                    reading_time_minutes: r.13,
                    published_at: r.14,
                    updated_at: r.15,
                }
            })
            .collect();

        Ok(Response::new(ListBlogPostsResponse { posts }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn get_blog_post_by_slug(
        &self,
        request: Request<GetBlogPostBySlugRequest>,
    ) -> Result<Response<BlogPostItem>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;

        let row = sqlx::query_as::<
            _,
            (
                Uuid,
                String,
                String,
                String,
                String,
                String,
                String,
                String,
                serde_json::Value,
                Vec<String>,
                Uuid,
                String,
                bool,
                i32,
                String,
                String,
            ),
        >(
            r#"
            SELECT
                id,
                slug,
                title,
                summary,
                content_markdown,
                cover_image_url,
                video_media_id,
                video_url,
                attachments,
                tags,
                author_id,
                author_name,
                is_published,
                reading_time_minutes,
                to_char(published_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            FROM blog_posts
            WHERE tenant_id = $1 AND slug = $2
            "#,
        )
        .bind(tenant_id)
        .bind(req.slug.trim())
        .fetch_optional(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let r = row.ok_or_else(|| Status::not_found("Blog post not found"))?;
        let attachments: Vec<AttachmentItem> = serde_json::from_value::<Vec<serde_json::Value>>(r.8)
            .unwrap_or_default()
            .into_iter()
            .map(|v| AttachmentItem {
                name: v["name"].as_str().unwrap_or("attachment").to_string(),
                file_type: v["fileType"]
                    .as_str()
                    .or_else(|| v["file_type"].as_str())
                    .unwrap_or("OTHER")
                    .to_string(),
                url: v["url"].as_str().unwrap_or("").to_string(),
            })
            .collect();

        Ok(Response::new(BlogPostItem {
            id: r.0.to_string(),
            slug: r.1,
            title: r.2,
            summary: r.3,
            content_markdown: r.4,
            cover_image_url: r.5,
            video_media_id: r.6,
            video_url: r.7,
            attachments,
            tags: r.9,
            author_id: r.10.to_string(),
            author_name: r.11,
            is_published: r.12,
            reading_time_minutes: r.13,
            published_at: r.14,
            updated_at: r.15,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn create_blog_post(
        &self,
        request: Request<CreateBlogPostRequest>,
    ) -> Result<Response<BlogPostItem>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let author_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;

        let post_id = Uuid::new_v4();
        let slug = if req.slug.trim().is_empty() {
            slugify_title(&req.title)
        } else {
            slugify_title(&req.slug)
        };
        let reading_mins = estimate_reading_minutes(&req.content_markdown);
        let author_name = if req.author_name.trim().is_empty() {
            "Binaq Editorial".to_string()
        } else {
            req.author_name.trim().to_string()
        };

        let attachments_json = serde_json::to_value(
            req.attachments
                .iter()
                .map(|a| {
                    serde_json::json!({
                        "name": a.name,
                        "fileType": a.file_type,
                        "url": a.url
                    })
                })
                .collect::<Vec<_>>(),
        )
        .unwrap_or_else(|_| serde_json::json!([]));

        let res = sqlx::query_as::<_, (String, String)>(
            r#"
            INSERT INTO blog_posts (
                id, tenant_id, slug, title, summary, content_markdown,
                cover_image_url, video_media_id, video_url, attachments,
                tags, author_id, author_name, is_published, reading_time_minutes
            )
            VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15)
            RETURNING
                to_char(published_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            "#,
        )
        .bind(post_id)
        .bind(tenant_id)
        .bind(&slug)
        .bind(req.title.trim())
        .bind(req.summary.trim())
        .bind(&req.content_markdown)
        .bind(req.cover_image_url.trim())
        .bind(req.video_media_id.trim())
        .bind(req.video_url.trim())
        .bind(&attachments_json)
        .bind(&req.tags)
        .bind(author_id)
        .bind(&author_name)
        .bind(req.is_published)
        .bind(reading_mins)
        .fetch_one(&self.db)
        .await;

                let (published_at, updated_at) = match res {
            Ok(ts) => ts,
            Err(sqlx::Error::Database(db_err)) if db_err.is_unique_violation() => {
                return Err(Status::already_exists(
                    "A blog post with this slug already exists",
                ));
            }
            Err(e) => return Err(Status::internal(e.to_string())),
        };

        Ok(Response::new(BlogPostItem {
            id: post_id.to_string(),
            slug,
            title: req.title.trim().to_string(),
            summary: req.summary.trim().to_string(),
            content_markdown: req.content_markdown,
            cover_image_url: req.cover_image_url.trim().to_string(),
            video_media_id: req.video_media_id.trim().to_string(),
            video_url: req.video_url.trim().to_string(),
            attachments: req.attachments,
            tags: req.tags,
            author_id: author_id.to_string(),
            author_name,
            is_published: req.is_published,
            reading_time_minutes: reading_mins,
            published_at,
            updated_at,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn update_blog_post(
        &self,
        request: Request<UpdateBlogPostRequest>,
    ) -> Result<Response<BlogPostItem>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let post_id = Uuid::parse_str(&req.post_id)
            .map_err(|_| Status::invalid_argument("Invalid post_id"))?;

        let slug = if req.slug.trim().is_empty() {
            slugify_title(&req.title)
        } else {
            slugify_title(&req.slug)
        };
        let reading_mins = estimate_reading_minutes(&req.content_markdown);

        let attachments_json = serde_json::to_value(
            req.attachments
                .iter()
                .map(|a| {
                    serde_json::json!({
                        "name": a.name,
                        "fileType": a.file_type,
                        "url": a.url
                    })
                })
                .collect::<Vec<_>>(),
        )
        .unwrap_or_else(|_| serde_json::json!([]));

        let row = sqlx::query_as::<_, (Uuid, String, String, String)>(
            r#"
            UPDATE blog_posts
            SET slug = $3,
                title = $4,
                summary = $5,
                content_markdown = $6,
                cover_image_url = $7,
                video_media_id = $8,
                video_url = $9,
                attachments = $10,
                tags = $11,
                is_published = $12,
                reading_time_minutes = $13,
                updated_at = NOW()
            WHERE id = $1 AND tenant_id = $2
            RETURNING
                author_id,
                author_name,
                to_char(published_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            "#,
        )
        .bind(post_id)
        .bind(tenant_id)
        .bind(&slug)
        .bind(req.title.trim())
        .bind(req.summary.trim())
        .bind(&req.content_markdown)
        .bind(req.cover_image_url.trim())
        .bind(req.video_media_id.trim())
        .bind(req.video_url.trim())
        .bind(&attachments_json)
        .bind(&req.tags)
        .bind(req.is_published)
        .bind(reading_mins)
        .fetch_optional(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let (author_id, author_name, published_at, updated_at) =
            row.ok_or_else(|| Status::not_found("Blog post not found"))?;

        Ok(Response::new(BlogPostItem {
            id: post_id.to_string(),
            slug,
            title: req.title.trim().to_string(),
            summary: req.summary.trim().to_string(),
            content_markdown: req.content_markdown,
            cover_image_url: req.cover_image_url.trim().to_string(),
            video_media_id: req.video_media_id.trim().to_string(),
            video_url: req.video_url.trim().to_string(),
            attachments: req.attachments,
            tags: req.tags,
            author_id: author_id.to_string(),
            author_name,
            is_published: req.is_published,
            reading_time_minutes: reading_mins,
            published_at,
            updated_at,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn delete_blog_post(
        &self,
        request: Request<DeleteEntityRequest>,
    ) -> Result<Response<MutateResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let post_id = Uuid::parse_str(&req.id)
            .map_err(|_| Status::invalid_argument("Invalid post_id"))?;

        sqlx::query("DELETE FROM blog_posts WHERE id = $1 AND tenant_id = $2")
            .bind(post_id)
            .bind(tenant_id)
            .execute(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(MutateResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn upsert_course_review(
        &self,
        request: Request<UpsertCourseReviewRequest>,
    ) -> Result<Response<CourseReviewItem>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;

        if !(1..=5).contains(&req.rating) {
            return Err(Status::invalid_argument("Rating must be between 1 and 5"));
        }

        // Require active or completed enrollment before reviewing
        let is_enrolled: bool = sqlx::query_scalar(
            "SELECT EXISTS(SELECT 1 FROM enrollments WHERE tenant_id = $1 AND user_id = $2 AND course_id = $3)",
        )
        .bind(tenant_id)
        .bind(user_id)
        .bind(course_id)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        if !is_enrolled {
            return Err(Status::permission_denied(
                "You must enroll in this course before submitting a review",
            ));
        }

        let reviewer_name = if req.reviewer_name.trim().is_empty() {
            "Learner".to_string()
        } else {
            req.reviewer_name.trim().to_string()
        };

        let (review_id, updated_at): (Uuid, String) = sqlx::query_as(
            r#"
            INSERT INTO course_reviews (id, tenant_id, course_id, user_id, reviewer_name, rating, comment, updated_at)
            VALUES ($1, $2, $3, $4, $5, $6, $7, NOW())
            ON CONFLICT (tenant_id, course_id, user_id)
            DO UPDATE SET
                reviewer_name = EXCLUDED.reviewer_name,
                rating = EXCLUDED.rating,
                comment = EXCLUDED.comment,
                updated_at = NOW()
            RETURNING id, to_char(updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            "#,
        )
        .bind(Uuid::new_v4())
        .bind(tenant_id)
        .bind(course_id)
        .bind(user_id)
        .bind(&reviewer_name)
        .bind(req.rating)
        .bind(req.comment.trim())
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(CourseReviewItem {
            id: review_id.to_string(),
            course_id: course_id.to_string(),
            user_id: user_id.to_string(),
            reviewer_name,
            rating: req.rating,
            comment: req.comment.trim().to_string(),
            updated_at,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn list_course_reviews(
        &self,
        request: Request<ListCourseReviewsRequest>,
    ) -> Result<Response<ListCourseReviewsResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;

        let (avg_rating, rev_count): (f64, i64) = sqlx::query_as(
            r#"
            SELECT
                COALESCE(ROUND(AVG(rating)::numeric, 1)::float8, 0.0),
                COUNT(*)
            FROM course_reviews
            WHERE tenant_id = $1 AND course_id = $2
            "#,
        )
        .bind(tenant_id)
        .bind(course_id)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let rows = sqlx::query_as::<_, (Uuid, Uuid, String, i32, String, String)>(
            r#"
            SELECT
                id,
                user_id,
                reviewer_name,
                rating,
                comment,
                to_char(updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            FROM course_reviews
            WHERE tenant_id = $1 AND course_id = $2
            ORDER BY updated_at DESC
            LIMIT 100
            "#,
        )
        .bind(tenant_id)
        .bind(course_id)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let reviews = rows
            .into_iter()
            .map(|(id, user_id, reviewer_name, rating, comment, updated_at)| CourseReviewItem {
                id: id.to_string(),
                course_id: course_id.to_string(),
                user_id: user_id.to_string(),
                reviewer_name,
                rating,
                comment,
                updated_at,
            })
            .collect();

        Ok(Response::new(ListCourseReviewsResponse {
            average_rating: avg_rating,
            review_count: rev_count as i32,
            reviews,
        }))
    }

        #[tracing::instrument(skip(self, request))]
    async fn submit_quiz_attempt(
        &self,
        request: Request<SubmitQuizAttemptRequest>,
    ) -> Result<Response<QuizAttemptItem>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let course_id = Uuid::parse_str(&req.course_id)
            .map_err(|_| Status::invalid_argument("Invalid course_id"))?;
        let lesson_id = Uuid::parse_str(&req.lesson_id)
            .map_err(|_| Status::invalid_argument("Invalid lesson_id"))?;

        let attempt_id = Uuid::new_v4();
        let student_name = if req.student_name.trim().is_empty() {
            "Learner".to_string()
        } else {
            req.student_name.trim().to_string()
        };
        let status_label = if req.has_open_ended {
            "NEEDS_REVIEW".to_string()
        } else {
            "GRADED".to_string()
        };

        let answers_vec: Vec<QuizAnswerJson> = req
            .answers
            .iter()
            .map(|a| QuizAnswerJson {
                question_id: a.question_id.clone(),
                prompt_markdown: a.prompt_markdown.clone(),
                question_type: a.question_type.clone(),
                selected_option_ids: a.selected_option_ids.clone(),
                open_answer_text: a.open_answer_text.clone(),
                is_correct: a.is_correct,
                points_awarded: a.points_awarded,
            })
            .collect();
        let answers_json = serde_json::to_value(&answers_vec)
            .map_err(|e| Status::internal(e.to_string()))?;

        let (submitted_at, graded_at): (String, Option<String>) = sqlx::query_as(
            r#"
            INSERT INTO quiz_attempts (
                id, tenant_id, course_id, lesson_id, user_id, student_name,
                score_pct, status, answers_json, instructor_feedback, submitted_at, graded_at
            )
            VALUES (
                $1, $2, $3, $4, $5, $6,
                $7, $8, $9, '', NOW(),
                CASE WHEN $8 = 'GRADED' THEN NOW() ELSE NULL END
            )
            RETURNING
                to_char(submitted_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(graded_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            "#,
        )
        .bind(attempt_id)
        .bind(tenant_id)
        .bind(course_id)
        .bind(lesson_id)
        .bind(user_id)
        .bind(&student_name)
        .bind(req.score_pct)
        .bind(&status_label)
        .bind(&answers_json)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        // Ensure enrollment exists and update lesson_progress + overall course completion %
        let enrollment_id: Uuid = sqlx::query_scalar(
            r#"
            INSERT INTO enrollments (id, tenant_id, user_id, course_id, status, completion_pct)
            VALUES ($1, $2, $3, $4, 'ACTIVE', 0.00)
            ON CONFLICT (tenant_id, user_id, course_id)
            DO UPDATE SET status = enrollments.status
            RETURNING id
            "#,
        )
        .bind(Uuid::new_v4())
        .bind(tenant_id)
        .bind(user_id)
        .bind(course_id)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        sqlx::query(
            r#"
            INSERT INTO lesson_progress (enrollment_id, lesson_id, is_completed, quiz_score, watch_time_seconds, updated_at)
            VALUES ($1, $2, TRUE, $3, 0, NOW())
            ON CONFLICT (enrollment_id, lesson_id)
            DO UPDATE SET
                is_completed = TRUE,
                quiz_score = EXCLUDED.quiz_score,
                updated_at = NOW()
            "#,
        )
        .bind(enrollment_id)
        .bind(lesson_id)
        .bind(req.score_pct)
        .execute(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let (total_lessons, completed_lessons): (i64, i64) = sqlx::query_as(
            r#"
            SELECT
                COUNT(l.id) AS total_lessons,
                COUNT(lp.lesson_id) FILTER (WHERE lp.is_completed = TRUE) AS completed_lessons
            FROM modules m
            JOIN lessons l ON l.module_id = m.id
            LEFT JOIN lesson_progress lp
                ON lp.lesson_id = l.id AND lp.enrollment_id = $2
            WHERE m.course_id = $1
            "#,
        )
        .bind(course_id)
        .bind(enrollment_id)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let pct = if total_lessons > 0 {
            (completed_lessons as f64 / total_lessons as f64) * 100.0
        } else {
            0.0
        };
        let enroll_status = if pct >= 100.0 && total_lessons > 0 {
            "COMPLETED"
        } else {
            "ACTIVE"
        };

        sqlx::query(
            r#"
            UPDATE enrollments
            SET completion_pct = ROUND($1::numeric, 2),
                status = $2,
                completed_at = CASE WHEN $2 = 'COMPLETED' THEN NOW() ELSE completed_at END
            WHERE id = $3
            "#,
        )
        .bind(pct)
        .bind(enroll_status)
        .bind(enrollment_id)
        .execute(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(QuizAttemptItem {
            id: attempt_id.to_string(),
            course_id: course_id.to_string(),
            lesson_id: lesson_id.to_string(),
            user_id: user_id.to_string(),
            student_name,
            score_pct: req.score_pct,
            status: status_label,
            answers: req.answers,
            instructor_feedback: String::new(),
            submitted_at,
            graded_at: graded_at.unwrap_or_default(),
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn list_quiz_attempts(
        &self,
        request: Request<ListQuizAttemptsRequest>,
    ) -> Result<Response<ListQuizAttemptsResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let lesson_id = Uuid::parse_str(&req.lesson_id)
            .map_err(|_| Status::invalid_argument("Invalid lesson_id"))?;

        let rows = sqlx::query_as::<
            _,
            (
                Uuid,
                Uuid,
                Uuid,
                String,
                f64,
                String,
                serde_json::Value,
                String,
                String,
                Option<String>,
            ),
        >(
            r#"
            SELECT
                id,
                course_id,
                user_id,
                student_name,
                score_pct::float8,
                status,
                answers_json,
                instructor_feedback,
                to_char(submitted_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(graded_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            FROM quiz_attempts
            WHERE tenant_id = $1
              AND lesson_id = $2
              AND ($3::BOOL = TRUE OR user_id = $4)
            ORDER BY submitted_at DESC
            LIMIT 100
            "#,
        )
                .bind(tenant_id)
        .bind(lesson_id)
        .bind(req.all_students)
        .bind(user_id)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let attempts = rows
            .into_iter()
            .map(
                |(
                    id,
                    course_id,
                    uid,
                    student_name,
                    score_pct,
                    status,
                    answers_val,
                    instructor_feedback,
                    submitted_at,
                    graded_at,
                )| {
                    let parsed_answers: Vec<QuizAnswerJson> =
                        serde_json::from_value(answers_val).unwrap_or_default();
                    let answers = parsed_answers
                        .into_iter()
                        .map(|a| QuizAnswerEntry {
                            question_id: a.question_id,
                            prompt_markdown: a.prompt_markdown,
                            question_type: a.question_type,
                            selected_option_ids: a.selected_option_ids,
                            open_answer_text: a.open_answer_text,
                            is_correct: a.is_correct,
                            points_awarded: a.points_awarded,
                        })
                        .collect();

                    QuizAttemptItem {
                        id: id.to_string(),
                        course_id: course_id.to_string(),
                        lesson_id: lesson_id.to_string(),
                        user_id: uid.to_string(),
                        student_name,
                        score_pct,
                        status,
                        answers,
                        instructor_feedback,
                        submitted_at,
                        graded_at: graded_at.unwrap_or_default(),
                    }
                },
            )
            .collect();

        Ok(Response::new(ListQuizAttemptsResponse { attempts }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn grade_quiz_attempt(
        &self,
        request: Request<GradeQuizAttemptRequest>,
    ) -> Result<Response<QuizAttemptItem>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;

        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let attempt_id = Uuid::parse_str(&req.attempt_id)
            .map_err(|_| Status::invalid_argument("Invalid attempt_id"))?;

        let answers_vec: Vec<QuizAnswerJson> = req
            .graded_answers
            .iter()
            .map(|a| QuizAnswerJson {
                question_id: a.question_id.clone(),
                prompt_markdown: a.prompt_markdown.clone(),
                question_type: a.question_type.clone(),
                selected_option_ids: a.selected_option_ids.clone(),
                open_answer_text: a.open_answer_text.clone(),
                is_correct: a.is_correct,
                points_awarded: a.points_awarded,
            })
            .collect();
        let answers_json = serde_json::to_value(&answers_vec)
            .map_err(|e| Status::internal(e.to_string()))?;

        let row = sqlx::query_as::<_, (Uuid, Uuid, Uuid, String, String, String)>(
            r#"
            UPDATE quiz_attempts
            SET score_pct = $3,
                status = 'GRADED',
                answers_json = $4,
                instructor_feedback = $5,
                graded_at = NOW()
            WHERE id = $1 AND tenant_id = $2
            RETURNING
                course_id,
                lesson_id,
                user_id,
                student_name,
                to_char(submitted_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                to_char(graded_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            "#,
        )
        .bind(attempt_id)
        .bind(tenant_id)
        .bind(req.updated_score_pct)
        .bind(&answers_json)
        .bind(req.instructor_feedback.trim())
        .fetch_optional(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let (course_id, lesson_id, student_id, student_name, submitted_at, graded_at) =
            row.ok_or_else(|| Status::not_found("Quiz attempt not found"))?;

        // Sync manually graded score into lesson_progress so gradebook & learner performance stay accurate
        sqlx::query(
            r#"
            UPDATE lesson_progress lp
            SET quiz_score = $1,
                updated_at = NOW()
            FROM enrollments e
            WHERE lp.enrollment_id = e.id
              AND e.tenant_id = $2
              AND e.course_id = $3
              AND e.user_id = $4
              AND lp.lesson_id = $5
            "#,
        )
        .bind(req.updated_score_pct)
        .bind(tenant_id)
        .bind(course_id)
        .bind(student_id)
        .bind(lesson_id)
        .execute(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(QuizAttemptItem {
            id: attempt_id.to_string(),
            course_id: course_id.to_string(),
            lesson_id: lesson_id.to_string(),
            user_id: student_id.to_string(),
            student_name,
            score_pct: req.updated_score_pct,
            status: "GRADED".to_string(),
            answers: req.graded_answers,
            instructor_feedback: req.instructor_feedback.trim().to_string(),
            submitted_at,
            graded_at,
        }))
    }
}

fn slugify_title(raw: &str) -> String {
    let cleaned: String = raw
        .to_lowercase()
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { '-' })
        .collect();
    let collapsed: String = cleaned
        .split('-')
        .filter(|part| !part.is_empty())
        .collect::<Vec<_>>()
        .join("-");
    if collapsed.is_empty() {
        format!("post-{}", &Uuid::new_v4().to_string()[..8])
    } else {
        collapsed
    }
}

fn estimate_reading_minutes(markdown: &str) -> i32 {
    let words = markdown.split_whitespace().count();
    ((words as f64 / 200.0).ceil() as i32).max(1)
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let tracer_provider = telemetry::init_tracer("lms-core-service")?;

    let secrets = vault::load_secrets("lms-core").await?;

    let db = PgPoolOptions::new()
        .max_connections(10)
        .connect(&secrets.database_url)
        .await?;

    let rmq_conn =
        Connection::connect(&secrets.rabbitmq_url, ConnectionProperties::default()).await?;
    let rmq_channel = rmq_conn.create_channel().await?;

    let addr = "0.0.0.0:50051".parse()?;
    let service = LmsServiceImpl { db, rmq_channel };

    tracing::info!("Binaq LMS Core gRPC Server listening on {}", addr);
    Server::builder()
        .add_service(LmsCoreServiceServer::new(service))
        .serve(addr)
        .await?;

    tracer_provider.shutdown()?;
    Ok(())
}
