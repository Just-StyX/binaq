use futures_lite::stream::StreamExt;
use lapin::{
    Connection, ConnectionProperties, ExchangeKind,
    options::{
        BasicAckOptions, BasicConsumeOptions, ExchangeDeclareOptions, QueueBindOptions,
        QueueDeclareOptions,
    },
    types::FieldTable,
};
use pgvector::Vector;
use serde::Deserialize;
use sqlx::{FromRow, PgPool, postgres::PgPoolOptions};
use std::collections::hash_map::DefaultHasher;
use std::hash::{Hash, Hasher};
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
    pub mod lxp {
        pub mod v1 {
            tonic::include_proto!("binaq.lxp.v1");
        }
    }
}

use binaq::lxp::v1::lxp_overlay_service_server::{LxpOverlayService, LxpOverlayServiceServer};
use binaq::lxp::v1::{
    CreatePlaylistRequest, FeedRequest, FeedResponse, LearningItem, PlaylistResponse,
    RelatedRequest,
};

#[derive(FromRow)]
struct FeedItemRow {
    id: Uuid,
    title: String,
    source_type: String,
    external_url: Option<String>,
    lms_course_id: Option<Uuid>,
    media_id: Option<Uuid>,
    skill_tags: Vec<String>,
    relevance_score: f32,
}

#[derive(Deserialize)]
struct CoursePublishedEvent {
    tenant_id: Uuid,
    course_id: Uuid,
    title: String,
    summary: Option<String>,
    embedding: Option<Vec<f32>>,
}

pub struct LxpServiceImpl {
    db: PgPool,
}

#[derive(Debug, Deserialize)]
struct ContentCreatedEvent {
    tenant_id: Uuid,
    media_id: Option<Uuid>,
    lms_course_id: Option<Uuid>,
    title: String,
    summary: Option<String>,
    external_url: Option<String>,
    #[serde(default)]
    skills: Vec<String>,
}

/// Computes an L2-normalized 1536-dimension pgvector literal string (`"[0.0123,...]"`)
/// deterministically from text tokens (swap with an HTTP embedding model in production).
fn compute_pgvector_literal(text: &str) -> String {
    const DIM: usize = 1536;
    let mut vec = vec![0.0_f32; DIM];

    for token in text.to_lowercase().split(|c: char| !c.is_alphanumeric()) {
        if token.is_empty() {
            continue;
        }
        let mut hasher = DefaultHasher::new();
        token.hash(&mut hasher);
        let h = hasher.finish();

        let idx = (h as usize) % DIM;
        let sign = if (h >> 63) == 0 { 1.0 } else { -1.0 };
        vec[idx] += sign;
    }

    let norm = vec.iter().map(|v| v * v).sum::<f32>().sqrt();
    if norm > 0.0 {
        for v in &mut vec {
            *v /= norm;
        }
    } else {
        vec[0] = 1.0;
    }

    let formatted: Vec<String> = vec.iter().map(|v| format!("{:.6}", v)).collect();
    format!("[{}]", formatted.join(","))
}

async fn start_rabbitmq_consumer(
    rmq_url: String,
    db: sqlx::PgPool,
) -> Result<(), Box<dyn std::error::Error + Send + Sync>> {
    let conn = Connection::connect(&rmq_url, ConnectionProperties::default()).await?;
    let channel = conn.create_channel().await?;

    // Declare topic exchange and durable queue
    channel
        .exchange_declare(
            "binaq.events".into(),
            ExchangeKind::Topic,
            ExchangeDeclareOptions {
                durable: true,
                ..Default::default()
            },
            FieldTable::default(),
        )
        .await?;

    let queue_name = "lxp.content.created.queue";
    channel
        .queue_declare(
            queue_name.into(),
            QueueDeclareOptions {
                durable: true,
                ..Default::default()
            },
            FieldTable::default(),
        )
        .await?;

    // Bind both routing keys so LMS course publications and content uploads are indexed
    for routing_key in ["course.published", "content.created"] {
        channel
            .queue_bind(
                queue_name.into(),
                "binaq.events".into(),
                routing_key.into(),
                QueueBindOptions::default(),
                FieldTable::default(),
            )
            .await?;
    }

    let mut consumer = channel
        .basic_consume(
            queue_name.into(),
            "lxp-overlay-consumer".into(),
            BasicConsumeOptions::default(),
            FieldTable::default(),
        )
        .await?;

    tracing::info!("LXP RabbitMQ consumer listening on 'course.published' and 'content.created'");

    while let Some(delivery) = consumer.next().await {
        let delivery = delivery?;
        match delivery.routing_key.as_str() {
            "course.published" => {
                match serde_json::from_slice::<CoursePublishedEvent>(&delivery.data) {
                    Ok(ev) => {
                        let embedding_lit = match &ev.embedding {
                            Some(vec) if !vec.is_empty() => format!(
                                "[{}]",
                                vec.iter()
                                    .map(|v| format!("{:.6}", v))
                                    .collect::<Vec<_>>()
                                    .join(",")
                            ),
                            _ => compute_pgvector_literal(&format!(
                                "{} {}",
                                ev.title,
                                ev.summary.as_deref().unwrap_or("")
                            )),
                        };

                        if let Err(err) = sqlx::query(
                        r#"
                        INSERT INTO learning_items (tenant_id, title, summary, source_type, lms_course_id, embedding)
                        VALUES ($1, $2, $3, 'LMS_COURSE', $4, $5::vector)
                        "#,
                    )
                    .bind(ev.tenant_id)
                    .bind(&ev.title)
                    .bind(&ev.summary)
                    .bind(ev.course_id)
                    .bind(&embedding_lit)
                    .execute(&db)
                    .await
                    {
                        tracing::error!("Failed to index published course '{}': {}", ev.title, err);
                    } else {
                        tracing::info!("Indexed published LMS course '{}' into pgvector", ev.title);
                    }
                    }
                    Err(err) => tracing::warn!("Invalid course.published payload skipped: {}", err),
                }
            }
            "content.created" => {
                match serde_json::from_slice::<ContentCreatedEvent>(&delivery.data) {
                    Ok(event) => {
                        if let Err(err) = index_learning_item(&db, &event).await {
                            tracing::error!(
                                "Failed to index learning item '{}': {}",
                                event.title,
                                err
                            );
                        } else {
                            tracing::info!(
                                "Indexed learning item '{}' (media_id={:?}) into pgvector",
                                event.title,
                                event.media_id
                            );
                        }
                    }
                    Err(err) => tracing::warn!("Invalid content.created payload skipped: {}", err),
                }
            }
            other => {
                tracing::debug!("Ignored unhandled routing key: {}", other);
            }
        }
        delivery.ack(BasicAckOptions::default()).await?;
    }

    Ok(())
}

async fn index_learning_item(
    db: &sqlx::PgPool,
    event: &ContentCreatedEvent,
) -> Result<(), sqlx::Error> {
    let combined_text = format!(
        "{} {} {}",
        event.title,
        event.summary.as_deref().unwrap_or(""),
        event.skills.join(" ")
    );
    let embedding_literal = compute_pgvector_literal(&combined_text);
    let source_type = if event.media_id.is_some() {
        "VIDEO"
    } else if event.lms_course_id.is_some() {
        "LMS_COURSE"
    } else {
        "EXTERNAL_ARTICLE"
    };

    let item_id = sqlx::query_scalar::<_, Uuid>(
        r#"
        INSERT INTO learning_items (tenant_id, title, summary, source_type, external_url, lms_course_id, media_id, embedding)
        VALUES ($1, $2, $3, $4, $5, $6, $7, $8::vector)
        RETURNING id
        "#,
    )
    .bind(event.tenant_id)
    .bind(&event.title)
    .bind(&event.summary)
    .bind(source_type)
    .bind(&event.external_url)
    .bind(event.lms_course_id)
    .bind(event.media_id)
    .bind(&embedding_literal)
    .fetch_one(db)
    .await?;

    // Upsert skills and link to item_skills
    for skill_name in &event.skills {
        let trimmed = skill_name.trim();
        if trimmed.is_empty() {
            continue;
        }
        let skill_id = sqlx::query_scalar::<_, Uuid>(
            r#"
            INSERT INTO skills (tenant_id, name, category)
            VALUES ($1, $2, 'General')
            ON CONFLICT (tenant_id, name) DO UPDATE SET name = EXCLUDED.name
            RETURNING id
            "#,
        )
        .bind(event.tenant_id)
        .bind(trimmed)
        .fetch_one(db)
        .await?;

        sqlx::query(
            r#"
            INSERT INTO item_skills (learning_item_id, skill_id)
            VALUES ($1, $2)
            ON CONFLICT DO NOTHING
            "#,
        )
        .bind(item_id)
        .bind(skill_id)
        .execute(db)
        .await?;
    }

    Ok(())
}

#[tonic::async_trait]
impl LxpOverlayService for LxpServiceImpl {
    #[tracing::instrument(skip(self, request))]
    async fn get_personalized_feed(
        &self,
        request: Request<FeedRequest>,
    ) -> Result<Response<FeedResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let user_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;

        let limit = req
            .pagination
            .map(|p| p.page_size.clamp(1, 50) as i64)
            .unwrap_or(10);

        let profile_vec: Option<Vector> = sqlx::query_scalar(
            "SELECT interest_embedding FROM learner_profiles WHERE user_id = $1 AND tenant_id = $2",
        )
        .bind(user_id)
        .bind(tenant_id)
        .fetch_optional(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?
        .flatten();

        let rows = if let Some(user_embedding) = profile_vec {
            sqlx::query_as::<_, FeedItemRow>(
                r#"
                SELECT
                    li.id,
                    li.title,
                    li.source_type,
                    li.external_url,
                    li.lms_course_id,
                    li.media_id,
                    COALESCE(ARRAY_AGG(s.name) FILTER (WHERE s.name IS NOT NULL), '{}') AS skill_tags,
                    (1.0 - (li.embedding <=> $2))::real AS relevance_score
                FROM learning_items li
                LEFT JOIN item_skills isk ON li.id = isk.learning_item_id
                LEFT JOIN skills s ON isk.skill_id = s.id
                WHERE li.tenant_id = $1 AND li.embedding IS NOT NULL
                GROUP BY li.id
                ORDER BY
                    CASE WHEN li.created_at > NOW() - INTERVAL '24 hours' THEN 0 ELSE 1 END ASC,
                    li.created_at DESC,
                    li.embedding <=> $2 ASC
                LIMIT $3
                "#,
            )
            .bind(tenant_id)
            .bind(user_embedding)
            .bind(limit)
            .fetch_all(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?
        } else {
            sqlx::query_as::<_, FeedItemRow>(
                r#"
                SELECT
                    li.id,
                    li.title,
                    li.source_type,
                    li.external_url,
                    li.lms_course_id,
                    li.media_id,
                    COALESCE(ARRAY_AGG(s.name) FILTER (WHERE s.name IS NOT NULL), '{}') AS skill_tags,
                    1.0::real AS relevance_score
                FROM learning_items li
                LEFT JOIN item_skills isk ON li.id = isk.learning_item_id
                LEFT JOIN skills s ON isk.skill_id = s.id
                WHERE li.tenant_id = $1
                GROUP BY li.id
                ORDER BY li.created_at DESC
                LIMIT $2
                "#,
            )
            .bind(tenant_id)
            .bind(limit)
            .fetch_all(&self.db)
            .await
            .map_err(|e| Status::internal(e.to_string()))?
        };

        let items = rows
            .into_iter()
            .map(|r| LearningItem {
                id: r.id.to_string(),
                title: r.title,
                source_type: r.source_type,
                external_url: r.external_url.unwrap_or_default(),
                lms_course_id: r.lms_course_id.map(|u| u.to_string()).unwrap_or_default(),
                media_id: r.media_id.map(|u| u.to_string()).unwrap_or_default(),
                skill_tags: r.skill_tags,
                relevance_score: r.relevance_score,
            })
            .collect();

        Ok(Response::new(FeedResponse { items }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn get_related_resources(
        &self,
        request: Request<RelatedRequest>,
    ) -> Result<Response<FeedResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let item_id = Uuid::parse_str(&req.learning_item_id)
            .map_err(|_| Status::invalid_argument("Invalid learning_item_id"))?;
        let limit = req.limit.clamp(1, 25) as i64;

        let rows = sqlx::query_as::<_, FeedItemRow>(
            r#"
            WITH target AS (
                SELECT embedding FROM learning_items WHERE id = $1 AND tenant_id = $2
            )
            SELECT
                li.id,
                li.title,
                li.source_type,
                li.external_url,
                li.lms_course_id,
                li.media_id,
                COALESCE(ARRAY_AGG(s.name) FILTER (WHERE s.name IS NOT NULL), '{}') AS skill_tags,
                (1.0 - (li.embedding <=> target.embedding))::real AS relevance_score
            FROM learning_items li
            CROSS JOIN target
            LEFT JOIN item_skills isk ON li.id = isk.learning_item_id
            LEFT JOIN skills s ON isk.skill_id = s.id
            WHERE li.tenant_id = $2
              AND li.id <> $1
              AND li.embedding IS NOT NULL
              AND target.embedding IS NOT NULL
            GROUP BY li.id, target.embedding
            ORDER BY li.embedding <=> target.embedding ASC
            LIMIT $3
            "#,
        )
        .bind(item_id)
        .bind(tenant_id)
        .bind(limit)
        .fetch_all(&self.db)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        let items = rows
            .into_iter()
            .map(|r| LearningItem {
                id: r.id.to_string(),
                title: r.title,
                source_type: r.source_type,
                external_url: r.external_url.unwrap_or_default(),
                lms_course_id: r.lms_course_id.map(|u| u.to_string()).unwrap_or_default(),
                media_id: r.media_id.map(|u| u.to_string()).unwrap_or_default(),
                skill_tags: r.skill_tags,
                relevance_score: r.relevance_score,
            })
            .collect();

        Ok(Response::new(FeedResponse { items }))
    }

    #[tracing::instrument(skip(self, request))]
    async fn create_playlist(
        &self,
        request: Request<CreatePlaylistRequest>,
    ) -> Result<Response<PlaylistResponse>, Status> {
        crate::telemetry::attach_parent_trace(request.metadata());
        let req = request.into_inner();
        let ctx = req
            .ctx
            .ok_or_else(|| Status::invalid_argument("Missing RequestContext"))?;
        let tenant_id = Uuid::parse_str(&ctx.tenant_id)
            .map_err(|_| Status::invalid_argument("Invalid tenant_id"))?;
        let creator_id = Uuid::parse_str(&ctx.user_id)
            .map_err(|_| Status::invalid_argument("Invalid user_id"))?;

        let mut tx = self
            .db
            .begin()
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

        let playlist_id: Uuid = sqlx::query_scalar(
            r#"
            INSERT INTO playlists (tenant_id, creator_id, title, is_public)
            VALUES ($1, $2, $3, $4)
            RETURNING id
            "#,
        )
        .bind(tenant_id)
        .bind(creator_id)
        .bind(&req.title)
        .bind(req.is_public)
        .fetch_one(&mut *tx)
        .await
        .map_err(|e| Status::internal(e.to_string()))?;

        for (idx, item_str) in req.learning_item_ids.iter().enumerate() {
            let item_uuid = Uuid::parse_str(item_str)
                .map_err(|_| Status::invalid_argument("Invalid learning_item_id in list"))?;

            sqlx::query(
                "INSERT INTO playlist_items (playlist_id, learning_item_id, position) VALUES ($1, $2, $3)",
            )
            .bind(playlist_id)
            .bind(item_uuid)
            .bind(idx as i32)
            .execute(&mut *tx)
            .await
            .map_err(|e| Status::internal(e.to_string()))?;
        }

        tx.commit()
            .await
            .map_err(|e| Status::internal(e.to_string()))?;

        Ok(Response::new(PlaylistResponse {
            playlist_id: playlist_id.to_string(),
            title: req.title,
            item_count: req.learning_item_ids.len() as i32,
        }))
    }
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let tracer_provider = telemetry::init_tracer("lxp-overlay-service")?;
    let secrets = vault::load_secrets("lxp-overlay").await?;
    let db = PgPoolOptions::new()
        .max_connections(10)
        .connect(&secrets.database_url)
        .await?;

    let worker_db = db.clone();
    let rmq_url = secrets.rabbitmq_url;
    tokio::spawn(async move {
        if let Err(e) = start_rabbitmq_consumer(rmq_url, worker_db).await {
            tracing::error!("RabbitMQ consumer exited with error: {}", e);
        }
    });

    let addr = "0.0.0.0:50052".parse()?;
    let service = LxpServiceImpl { db };

    tracing::info!("Binaq LXP Overlay gRPC Server listening on {}", addr);
    Server::builder()
        .add_service(LxpOverlayServiceServer::new(service))
        .serve(addr)
        .await?;

    tracer_provider.shutdown()?;
    Ok(())
}
