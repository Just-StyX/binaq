use lapin::{Connection, ConnectionProperties, options::*, types::FieldTable};
use serde::Deserialize;
use sqlx::{PgPool, postgres::PgPoolOptions};
use std::{pin::Pin, sync::Arc};
use tokio::sync::broadcast;
use tokio_stream::{Stream, StreamExt, wrappers::BroadcastStream};
use tonic::{Request, Response, Status, transport::Server};
use uuid::Uuid;

mod mailer;
mod scheduler;
mod telemetry;
mod vault;

use mailer::Mailer;

pub mod proto {
    pub mod common {
        pub mod v1 {
            tonic::include_proto!("binaq.common.v1");
        }
    }
    pub mod analytics {
        pub mod v1 {
            tonic::include_proto!("binaq.analytics.v1");
        }
    }
}

use proto::analytics::v1::{
    AckResponse, CourseEngagementItem, DailyMetricPoint, GetPlatformAnalyticsRequest,
    ListNotificationsRequest, ListNotificationsResponse, MarkAllNotificationsReadRequest,
    MarkNotificationReadRequest, NotificationItem, PlatformAnalyticsResponse,
    StreamNotificationsRequest,
    analytics_notification_service_server::{
        AnalyticsNotificationService, AnalyticsNotificationServiceServer,
    },
};

use crate::proto::analytics::v1::{
    CancelScheduledTaskRequest, ListScheduledTasksRequest, ListScheduledTasksResponse,
    ScheduleTaskRequest, ScheduledTaskItem, SendContactInquiryRequest,
    UpsertNotificationPreferencesRequest,
};

#[derive(Clone, Debug)]
struct LiveNotification {
    tenant_id: String,
    recipient_user_id: String,
    item: NotificationItem,
}

pub(crate) struct AppState {
    pub db: PgPool,
    pub tx: broadcast::Sender<LiveNotification>,
    pub mailer: Mailer,
}

#[allow(dead_code)]
#[derive(Deserialize)]
struct DomainEvent {
    tenant_id: String,
    user_id: String,
    #[serde(default)]
    course_id: String,
    #[serde(default)]
    lesson_id: String,
    #[serde(default)]
    author_name: String,
    #[serde(default)]
    author_role: String,
    #[serde(default)]
    body: String,
    #[serde(default)]
    completed: bool,
    #[serde(default = "default_neg_one")]
    quiz_score: f64,
    #[serde(default)]
    watch_time_seconds: i32,
    #[serde(default)]
    instructor_id: String,
    #[serde(default)]
    student_name: String,
    #[serde(default)]
    student_email: String,
    #[serde(default)]
    starts_at: String,
    #[serde(default)]
    room_url: String,
    #[serde(default)]
    agenda: String,
}

fn default_neg_one() -> f64 {
    -1.0
}

#[tonic::async_trait]
impl AnalyticsNotificationService for Arc<AppState> {
    #[tracing::instrument(skip(self, request))]
    async fn list_notifications(
        &self,
        request: Request<ListNotificationsRequest>,
    ) -> Result<Response<ListNotificationsResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let limit = if req.limit <= 0 {
            25
        } else {
            req.limit.min(100)
        } as i64;

        let rows = sqlx::query_as::<_, (Uuid, String, String, String, String, bool, String)>(
            r#"
            SELECT id, event_type, title, message, action_url, is_read,
                   to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
            FROM notifications
            WHERE tenant_id = $1 AND recipient_user_id = $2
            ORDER BY created_at DESC
            LIMIT $3
            "#,
        )
        .bind(tenant_id)
        .bind(user_id)
        .bind(limit)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let unread_count: i64 = sqlx::query_scalar(
            "SELECT COUNT(*) FROM notifications WHERE tenant_id = $1 AND recipient_user_id = $2 AND is_read = FALSE",
        )
        .bind(tenant_id)
        .bind(user_id)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let notifications = rows
            .into_iter()
            .map(
                |(id, event_type, title, message, action_url, is_read, created_at)| {
                    NotificationItem {
                        id: id.to_string(),
                        event_type,
                        title,
                        message,
                        action_url,
                        is_read,
                        created_at,
                    }
                },
            )
            .collect();

        Ok(Response::new(ListNotificationsResponse {
            notifications,
            unread_count: unread_count as i32,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn mark_notification_read(
        &self,
        request: Request<MarkNotificationReadRequest>,
    ) -> Result<Response<AckResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let notif_id = Uuid::parse_str(&req.notification_id)
            .map_err(|_| Status::invalid_argument("Invalid notification_id"))?;

        sqlx::query(
            "UPDATE notifications SET is_read = TRUE WHERE id = $1 AND recipient_user_id = $2",
        )
        .bind(notif_id)
        .bind(user_id)
        .execute(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(AckResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn mark_all_notifications_read(
        &self,
        request: Request<MarkAllNotificationsReadRequest>,
    ) -> Result<Response<AckResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;

        sqlx::query("UPDATE notifications SET is_read = TRUE WHERE tenant_id = $1 AND recipient_user_id = $2")
            .bind(tenant_id)
            .bind(user_id)
            .execute(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(AckResponse { success: true }))
    }

    type StreamNotificationsStream =
        Pin<Box<dyn Stream<Item = Result<NotificationItem, Status>> + Send + 'static>>;

    #[tracing::instrument(skip(self, request))]
    async fn stream_notifications(
        &self,
        request: Request<StreamNotificationsRequest>,
    ) -> Result<Response<Self::StreamNotificationsStream>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let target_tenant = ctx.tenant_id;
        let target_user = ctx.user_id;

        let rx = self.tx.subscribe();
        let stream = BroadcastStream::new(rx).filter_map(move |msg| match msg {
            Ok(notif)
                if notif.tenant_id == target_tenant && notif.recipient_user_id == target_user =>
            {
                Some(Ok(notif.item))
            }
            _ => None,
        });

        Ok(Response::new(Box::pin(stream)))
    }

    #[tracing::instrument(skip(self, request))]
    async fn get_platform_analytics(
        &self,
        request: Request<GetPlatformAnalyticsRequest>,
    ) -> Result<Response<PlatformAnalyticsResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let days = if req.days <= 0 { 14 } else { req.days.min(90) };

        let (active_learners, lessons_done, quizzes_taken, avg_quiz, watch_sec): (
            i64,
            i64,
            i64,
            Option<f64>,
            Option<i64>,
        ) = sqlx::query_as(
            r#"
            SELECT
                COUNT(DISTINCT user_id),
                COUNT(*) FILTER (WHERE event_type = 'LESSON_COMPLETED'),
                COUNT(*) FILTER (WHERE quiz_score IS NOT NULL AND quiz_score >= 0),
                AVG(quiz_score) FILTER (WHERE quiz_score IS NOT NULL AND quiz_score >= 0),
                SUM(watch_time_seconds)
            FROM learning_activity_events
            WHERE tenant_id = $1 AND occurred_at >= NOW() - ($2 || ' days')::INTERVAL
            "#,
        )
        .bind(tenant_id)
        .bind(days.to_string())
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let daily_rows = sqlx::query_as::<_, (String, i64, i64, i64, Option<i64>)>(
            r#"
            SELECT
                to_char(date_trunc('day', occurred_at AT TIME ZONE 'UTC'), 'YYYY-MM-DD') AS day,
                COUNT(DISTINCT user_id),
                COUNT(*) FILTER (WHERE event_type = 'LESSON_COMPLETED'),
                COUNT(*) FILTER (WHERE quiz_score IS NOT NULL AND quiz_score >= 0),
                SUM(watch_time_seconds)
            FROM learning_activity_events
            WHERE tenant_id = $1 AND occurred_at >= NOW() - ($2 || ' days')::INTERVAL
            GROUP BY day
            ORDER BY day ASC
            "#,
        )
        .bind(tenant_id)
        .bind(days.to_string())
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let daily_series = daily_rows
            .into_iter()
            .map(
                |(date, learners, completed, quizzes, w_sec)| DailyMetricPoint {
                    date,
                    active_learners: learners as i32,
                    lessons_completed: completed as i32,
                    quizzes_submitted: quizzes as i32,
                    watch_minutes: (w_sec.unwrap_or(0) / 60) as i32,
                },
            )
            .collect();

        let course_rows = sqlx::query_as::<_, (Uuid, i64, i64, Option<f64>, Option<i64>)>(
            r#"
            SELECT
                course_id,
                COUNT(*),
                COUNT(*) FILTER (WHERE event_type = 'COURSE_COMPLETED'),
                AVG(quiz_score) FILTER (WHERE quiz_score IS NOT NULL AND quiz_score >= 0),
                SUM(watch_time_seconds)
            FROM learning_activity_events
            WHERE tenant_id = $1 AND course_id IS NOT NULL
            GROUP BY course_id
            ORDER BY COUNT(*) DESC
            LIMIT 10
            "#,
        )
        .bind(tenant_id)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let top_courses = course_rows
            .into_iter()
            .map(
                |(cid, events, completions, c_avg, w_sec)| CourseEngagementItem {
                    course_id: cid.to_string(),
                    total_events: events as i32,
                    completions: completions as i32,
                    average_quiz_score: ((c_avg.unwrap_or(0.0) * 10.0).round()) / 10.0,
                    total_watch_minutes: (w_sec.unwrap_or(0) / 60) as i32,
                },
            )
            .collect();

        Ok(Response::new(PlatformAnalyticsResponse {
            total_active_learners: active_learners as i32,
            total_lessons_completed: lessons_done as i32,
            total_quizzes_submitted: quizzes_taken as i32,
            average_quiz_score: ((avg_quiz.unwrap_or(0.0) * 10.0).round()) / 10.0,
            total_watch_minutes: (watch_sec.unwrap_or(0) / 60) as i32,
            daily_series,
            top_courses,
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn upsert_notification_preferences(
        &self,
        request: Request<UpsertNotificationPreferencesRequest>,
    ) -> Result<Response<AckResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;

        sqlx::query(
             r#"
             INSERT INTO user_notification_preferences (tenant_id, user_id, email, email_enabled, weekly_digest_enabled, updated_at)
             VALUES ($1, $2, $3, $4, $5, NOW())
             ON CONFLICT (tenant_id, user_id)
             DO UPDATE SET
                 email = EXCLUDED.email,
                 email_enabled = EXCLUDED.email_enabled,
                 weekly_digest_enabled = EXCLUDED.weekly_digest_enabled,
                 updated_at = NOW()
             "#,
         )
         .bind(tenant_id)
         .bind(user_id)
         .bind(req.email.trim())
         .bind(req.email_enabled)
         .bind(req.weekly_digest_enabled)
         .execute(&self.db)
         .await
         .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(AckResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn schedule_task(
        &self,
        request: Request<ScheduleTaskRequest>,
    ) -> Result<Response<ScheduledTaskItem>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let created_by = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;

        let course_uuid = if req.course_id.trim().is_empty() {
            None
        } else {
            Some(
                Uuid::parse_str(req.course_id.trim())
                    .map_err(|_| Status::invalid_argument("Invalid course_id"))?,
            )
        };

        let run_at_dt = chrono::DateTime::parse_from_rfc3339(req.run_at_iso.trim())
            .map_err(|_| {
                Status::invalid_argument("run_at_iso must be valid ISO-8601 / RFC-3339 timestamp")
            })?
            .with_timezone(&chrono::Utc);

        let recipient_uuids: Vec<Uuid> = req
            .recipient_user_ids
            .iter()
            .filter_map(|id| Uuid::parse_str(id.trim()).ok())
            .collect();

        let recurrence_opt = if req.recurrence_interval_seconds > 0 {
            Some(req.recurrence_interval_seconds)
        } else {
            None
        };

        let task_id = Uuid::new_v4();
        let task_type = if req.task_type.trim().is_empty() {
            "LIVE_CLASS_REMINDER"
        } else {
            req.task_type.trim()
        };
        let action_url = if req.action_url.trim().is_empty() {
            "/dashboard"
        } else {
            req.action_url.trim()
        };

        let formatted_run_at: String = sqlx::query_scalar(
            r#"
             INSERT INTO scheduled_tasks (
                 id, tenant_id, course_id, created_by_user_id, task_type,
                 title, message, action_url, recipient_emails, recipient_user_ids,
                 run_at, recurrence_interval_seconds
             )
             VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12)
             RETURNING to_char(run_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
             "#,
        )
        .bind(task_id)
        .bind(tenant_id)
        .bind(course_uuid)
        .bind(created_by)
        .bind(task_type)
        .bind(req.title.trim())
        .bind(req.message.trim())
        .bind(action_url)
        .bind(&req.recipient_emails)
        .bind(&recipient_uuids)
        .bind(run_at_dt)
        .bind(recurrence_opt)
        .fetch_one(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(ScheduledTaskItem {
            id: task_id.to_string(),
            course_id: req.course_id,
            task_type: task_type.to_string(),
            title: req.title,
            message: req.message,
            action_url: action_url.to_string(),
            run_at: formatted_run_at,
            recurrence_interval_seconds: recurrence_opt.unwrap_or(0),
            status: "PENDING".to_string(),
        }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn list_scheduled_tasks(
        &self,
        request: Request<ListScheduledTasksRequest>,
    ) -> Result<Response<ListScheduledTasksResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;

        let course_filter = Uuid::parse_str(req.course_id.trim()).ok();

        let rows = sqlx::query_as::<
            _,
            (
                Uuid,
                Option<Uuid>,
                String,
                String,
                String,
                String,
                String,
                Option<i32>,
                String,
            ),
        >(
            r#"
             SELECT
                 id,
                 course_id,
                 task_type,
                 title,
                 message,
                 action_url,
                 to_char(run_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
                 recurrence_interval_seconds,
                 status
             FROM scheduled_tasks
             WHERE tenant_id = $1
               AND ($2::UUID IS NULL OR course_id = $2)
             ORDER BY run_at DESC
             LIMIT 50
             "#,
        )
        .bind(tenant_id)
        .bind(course_filter)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let tasks = rows
            .into_iter()
            .map(
                |(id, cid, task_type, title, message, action_url, run_at, rec_sec, status)| {
                    ScheduledTaskItem {
                        id: id.to_string(),
                        course_id: cid.map(|u| u.to_string()).unwrap_or_default(),
                        task_type,
                        title,
                        message,
                        action_url,
                        run_at,
                        recurrence_interval_seconds: rec_sec.unwrap_or(0),
                        status,
                    }
                },
            )
            .collect();

        Ok(Response::new(ListScheduledTasksResponse { tasks }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn cancel_scheduled_task(
        &self,
        request: Request<CancelScheduledTaskRequest>,
    ) -> Result<Response<AckResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let task_id = Uuid::parse_str(&req.task_id)
            .map_err(|_| Status::invalid_argument("Invalid task_id"))?;

        sqlx::query(
             "UPDATE scheduled_tasks SET status = 'CANCELLED' WHERE id = $1 AND tenant_id = $2 AND status = 'PENDING'",
         )
         .bind(task_id)
         .bind(tenant_id)
         .execute(&self.db)
         .await
         .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(AckResponse { success: true }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn send_contact_inquiry(
        &self,
        request: Request<SendContactInquiryRequest>,
    ) -> Result<Response<AckResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();

        let support_email =
            std::env::var("SUPPORT_EMAIL").unwrap_or_else(|_| "support@binaq.local".into());

        let subject = format!("[Binaq {}] Inquiry from {}", req.topic, req.sender_name);
        let heading = format!("New {} Inquiry", req.topic);
        let body = format!(
            "From: {} ({})\n\n{}",
            req.sender_name, req.sender_email, req.message
        );

        self.mailer
            .send_notification_email(&support_email, &subject, &heading, &body, "/contact")
            .await
            .map_err(Status::internal)?;

        Ok(Response::new(AckResponse { success: true }))
    }
}

async fn insert_and_broadcast(
    state: &Arc<AppState>,
    tenant_id: Uuid,
    recipient_id: Uuid,
    event_type: &str,
    title: &str,
    message: &str,
    action_url: &str,
) {
    let id = Uuid::new_v4();
    if let Ok(created_at) = sqlx::query_scalar::<_, String>(
        r#"
        INSERT INTO notifications (id, tenant_id, recipient_user_id, event_type, title, message, action_url)
        VALUES ($1, $2, $3, $4, $5, $6, $7)
        RETURNING to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
        "#,
    )
    .bind(id)
    .bind(tenant_id)
    .bind(recipient_id)
    .bind(event_type)
    .bind(title)
    .bind(message)
    .bind(action_url)
    .fetch_one(&state.db)
    .await
    {
        let _ = state.tx.send(LiveNotification {
            tenant_id: tenant_id.to_string(),
            recipient_user_id: recipient_id.to_string(),
            item: NotificationItem {
                id: id.to_string(),
                event_type: event_type.to_string(),
                title: title.to_string(),
                message: message.to_string(),
                action_url: action_url.to_string(),
                is_read: false,
                created_at,
            },
        });
    }
}

async fn run_rabbitmq_consumer(state: Arc<AppState>, amqp_url: String) {
    let conn = Connection::connect(&amqp_url, ConnectionProperties::default())
        .await
        .expect("Failed to connect to RabbitMQ");
    let channel = conn.create_channel().await.expect("Failed to open channel");

    let queue_name = "analytics_notifications_queue";
    channel
        .queue_declare(
            queue_name.into(),
            QueueDeclareOptions::default(),
            FieldTable::default(),
        )
        .await
        .expect("Failed to declare queue");

    for key in [
        "learning.progress",
        "course.completed",
        "lesson.comment.created",
        "office_hours.booked",
    ] {
        channel
            .queue_bind(
                queue_name.into(),
                "binaq.events".into(),
                key.into(),
                QueueBindOptions::default(),
                FieldTable::default(),
            )
            .await
            .expect("Failed to bind routing key");
    }

    let mut consumer = channel
        .basic_consume(
            queue_name.into(),
            "analytics-worker".into(),
            BasicConsumeOptions::default(),
            FieldTable::default(),
        )
        .await
        .expect("Failed to start consumer");

    while let Some(delivery) = futures_lite::StreamExt::next(&mut consumer).await {
        if let Ok(del) = delivery {
            let routing_key = del.routing_key.as_str().to_string();
            if let Ok(ev) = serde_json::from_slice::<DomainEvent>(&del.data) {
                if let (Ok(tenant_id), Ok(user_id)) =
                    (Uuid::parse_str(&ev.tenant_id), Uuid::parse_str(&ev.user_id))
                {
                    let course_uuid = Uuid::parse_str(&ev.course_id).ok();
                    let lesson_uuid = Uuid::parse_str(&ev.lesson_id).ok();

                    match routing_key.as_str() {
                        "learning.progress" => {
                            let event_label = if ev.completed {
                                "LESSON_COMPLETED"
                            } else if ev.quiz_score >= 0.0 {
                                "QUIZ_SUBMITTED"
                            } else {
                                "WATCH_HEARTBEAT"
                            };
                            let score_opt = if ev.quiz_score >= 0.0 {
                                Some(ev.quiz_score)
                            } else {
                                None
                            };
                            let _ = sqlx::query(
                                r#"
                                INSERT INTO learning_activity_events
                                    (tenant_id, user_id, course_id, lesson_id, event_type, quiz_score, watch_time_seconds)
                                VALUES ($1, $2, $3, $4, $5, $6, $7)
                                "#,
                            )
                            .bind(tenant_id)
                            .bind(user_id)
                            .bind(course_uuid)
                            .bind(lesson_uuid)
                            .bind(event_label)
                            .bind(score_opt)
                            .bind(ev.watch_time_seconds.max(0))
                            .execute(&state.db)
                            .await;
                        }
                        "course.completed" => {
                            let action_url = format!("/courses/{}", ev.course_id);
                            let title = "Course Completed!";
                            let message = "Congratulations! Your PDF Certificate of Completion is ready to download.";

                            let _ = sqlx::query(
                                r#"
                                INSERT INTO learning_activity_events (tenant_id, user_id, course_id, event_type)
                                VALUES ($1, $2, $3, 'COURSE_COMPLETED')
                                "#,
                            )
                            .bind(tenant_id)
                            .bind(user_id)
                            .bind(course_uuid)
                            .execute(&state.db)
                            .await;

                            insert_and_broadcast(
                                &state,
                                tenant_id,
                                user_id,
                                "COURSE_COMPLETED",
                                title,
                                message,
                                &action_url,
                            )
                            .await;

                            if let Ok(Some(recipient_email)) = sqlx::query_scalar::<_, String>(
                                r#"
                                SELECT email
                                FROM user_notification_preferences
                                WHERE tenant_id = $1
                                  AND user_id = $2
                                  AND email_enabled = TRUE
                                  AND email <> ''
                                "#,
                            )
                            .bind(tenant_id)
                            .bind(user_id)
                            .fetch_optional(&state.db)
                            .await
                            {
                                if let Err(err) = state
                                    .mailer
                                    .send_notification_email(
                                        &recipient_email,
                                        title,
                                        title,
                                        message,
                                        &action_url,
                                    )
                                    .await
                                {
                                    tracing::warn!(
                                        "Failed to send course completion email to {}: {}",
                                        recipient_email,
                                        err
                                    );
                                }
                            }
                        }

                        "lesson.comment.created" => {
                            insert_and_broadcast(
                                &state,
                                tenant_id,
                                user_id,
                                "DISCUSSION_POSTED",
                                &format!("New Q&A Post by {}", ev.author_name),
                                &ev.body,
                                &format!("/courses/{}", ev.course_id),
                            )
                            .await;
                        }
                        "office_hours.booked" => {
                            if let Ok(inst_uuid) = Uuid::parse_str(&ev.instructor_id) {
                                let title =
                                    format!("1-on-1 Office Hours Booked by {}", ev.student_name);
                                let msg = if ev.agenda.is_empty() {
                                    format!(
                                        "Scheduled for {}. Join room: {}",
                                        ev.starts_at, ev.room_url
                                    )
                                } else {
                                    format!("Scheduled for {} — Topic: {}", ev.starts_at, ev.agenda)
                                };

                                insert_and_broadcast(
                                    &state,
                                    tenant_id,
                                    inst_uuid,
                                    "OFFICE_HOURS_BOOKED",
                                    &title,
                                    &msg,
                                    &ev.room_url,
                                )
                                .await;

                                // Auto-schedule 15-minute pre-session reminder for both student & instructor
                                if let Ok(starts_dt) =
                                    chrono::DateTime::parse_from_rfc3339(&ev.starts_at)
                                {
                                    let remind_at = starts_dt.with_timezone(&chrono::Utc)
                                        - chrono::Duration::minutes(15);
                                    let recipients = vec![user_id, inst_uuid];
                                    let emails: Vec<String> = if ev.student_email.is_empty() {
                                        vec![]
                                    } else {
                                        vec![ev.student_email.clone()]
                                    };

                                    let _ = sqlx::query(
                                        r#"
                                        INSERT INTO scheduled_tasks (
                                            id, tenant_id, course_id, created_by_user_id, task_type,
                                            title, message, action_url, recipient_emails, recipient_user_ids, run_at
                                        )
                                        VALUES ($1, $2, $3, $4, 'OFFICE_HOURS_REMINDER', $5, $6, $7, $8, $9, $10)
                                        "#,
                                    )
                                    .bind(Uuid::new_v4())
                                    .bind(tenant_id)
                                    .bind(course_uuid)
                                    .bind(user_id)
                                    .bind("Reminder: 1-on-1 Office Hours starts in 15 minutes")
                                    .bind(&msg)
                                    .bind(&ev.room_url)
                                    .bind(&emails)
                                    .bind(&recipients)
                                    .bind(remind_at)
                                    .execute(&state.db)
                                    .await;
                                }
                            }
                        }
                        _ => {}
                    }
                }
            }
            let _ = del.ack(BasicAckOptions::default()).await;
        }
    }
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let tracer_provider = telemetry::init_tracer("analytics-notification-service")?;

    let secrets = vault::load_secrets("analytics-notification").await?;

    let db = PgPoolOptions::new()
        .max_connections(10)
        .connect(&secrets.database_url)
        .await?;

    let mailer = Mailer::from_secrets(&secrets)?;
    let (tx, _rx) = broadcast::channel(256);
    let state = Arc::new(AppState { db, tx, mailer });

    let consumer_state = Arc::clone(&state);
    let rmq_url = secrets.rabbitmq_url.clone();
    tokio::spawn(async move {
        run_rabbitmq_consumer(consumer_state, rmq_url).await;
    });

    let scheduler_state = Arc::clone(&state);
    tokio::spawn(async move {
        scheduler::run_scheduler_loop(scheduler_state).await;
    });

    let addr = "0.0.0.0:50054".parse()?;
    tracing::info!("Analytics & Notification gRPC Server listening on {}", addr);

    Server::builder()
        .add_service(AnalyticsNotificationServiceServer::new(state))
        .serve(addr)
        .await?;

    tracer_provider.shutdown()?;
    Ok(())
}
