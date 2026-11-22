use lapin::{options::*, types::FieldTable, Connection, ConnectionProperties};
use serde::Deserialize;
use sqlx::{postgres::PgPoolOptions, PgPool};
use std::{pin::Pin, sync::Arc};
use tokio::sync::broadcast;
use tokio_stream::{wrappers::BroadcastStream, Stream, StreamExt};
use tonic::{transport::Server, Request, Response, Status};
use uuid::Uuid;

mod telemetry;
mod vault;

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
    analytics_notification_service_server::{
        AnalyticsNotificationService, AnalyticsNotificationServiceServer,
    },
    AckResponse, CourseEngagementItem, DailyMetricPoint, GetPlatformAnalyticsRequest,
    ListNotificationsRequest, ListNotificationsResponse, MarkAllNotificationsReadRequest,
    MarkNotificationReadRequest, NotificationItem, PlatformAnalyticsResponse,
    StreamNotificationsRequest,
};

#[derive(Clone, Debug)]
struct LiveNotification {
    tenant_id: String,
    recipient_user_id: String,
    item: NotificationItem,
}

struct AppState {
    db: PgPool,
    tx: broadcast::Sender<LiveNotification>,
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
        let ctx = req.ctx.ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let limit = if req.limit <= 0 { 25 } else { req.limit.min(100) } as i64;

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
            .map(|(id, event_type, title, message, action_url, is_read, created_at)| {
                NotificationItem {
                    id: id.to_string(),
                    event_type,
                    title,
                    message,
                    action_url,
                    is_read,
                    created_at,
                }
            })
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
        let ctx = req.ctx.ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;
        let notif_id = Uuid::parse_str(&req.notification_id)
            .map_err(|_| Status::invalid_argument("Invalid notification_id"))?;

        sqlx::query("UPDATE notifications SET is_read = TRUE WHERE id = $1 AND recipient_user_id = $2")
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
        let ctx = req.ctx.ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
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
        let ctx = req.ctx.ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
        let target_tenant = ctx.tenant_id;
        let target_user = ctx.user_id;

        let rx = self.tx.subscribe();
        let stream = BroadcastStream::new(rx).filter_map(move |msg| match msg {
            Ok(notif)
                if notif.tenant_id == target_tenant
                    && notif.recipient_user_id == target_user =>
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
        let ctx = req.ctx.ok_or_else(|| Status::invalid_argument("Missing ctx"))?;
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
            .map(|(date, learners, completed, quizzes, w_sec)| DailyMetricPoint {
                date,
                active_learners: learners as i32,
                lessons_completed: completed as i32,
                quizzes_submitted: quizzes as i32,
                watch_minutes: (w_sec.unwrap_or(0) / 60) as i32,
            })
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
            .map(|(cid, events, completions, c_avg, w_sec)| CourseEngagementItem {
                course_id: cid.to_string(),
                total_events: events as i32,
                completions: completions as i32,
                average_quiz_score: ((c_avg.unwrap_or(0.0) * 10.0).round()) / 10.0,
                total_watch_minutes: (w_sec.unwrap_or(0) / 60) as i32,
            })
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
        .queue_declare(queue_name.into(), QueueDeclareOptions::default(), FieldTable::default())
        .await
        .expect("Failed to declare queue");

    for key in ["learning.progress", "course.completed", "lesson.comment.created"] {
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
                                "Course Completed!",
                                "Congratulations! Your PDF Certificate of Completion is ready to download.",
                                &format!("/courses/{}", ev.course_id),
                            )
                            .await;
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

    let (tx, _rx) = broadcast::channel(256);
    let state = Arc::new(AppState { db, tx });

    let consumer_state = Arc::clone(&state);
    let rmq_url = secrets.rabbitmq_url.clone();
    tokio::spawn(async move {
        run_rabbitmq_consumer(consumer_state, rmq_url).await;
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

