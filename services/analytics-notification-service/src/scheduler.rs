use crate::{AppState, insert_and_broadcast};
use std::{sync::Arc, time::Duration};
use uuid::Uuid;

pub async fn run_scheduler_loop(state: Arc<AppState>) {
    let mut ticker = tokio::time::interval(Duration::from_secs(15));
    tracing::info!("Background notification & email scheduler started (15s tick)");

    loop {
        ticker.tick().await;
        if let Err(err) = process_due_tasks(&state).await {
            tracing::error!("Scheduler tick error: {}", err);
        }
    }
}

async fn process_due_tasks(state: &Arc<AppState>) -> Result<(), sqlx::Error> {
    let due_tasks = sqlx::query_as::<
        _,
        (
            Uuid,
            Uuid,
            String,
            String,
            String,
            String,
            Vec<String>,
            Vec<Uuid>,
            Option<i32>,
        ),
    >(
        r#"
        WITH claimed AS (
            SELECT id
            FROM scheduled_tasks
            WHERE status = 'PENDING' AND run_at <= NOW()
            ORDER BY run_at ASC
            LIMIT 20
            FOR UPDATE SKIP LOCKED
        )
        UPDATE scheduled_tasks st
        SET status = 'PROCESSING'
        FROM claimed
        WHERE st.id = claimed.id
        RETURNING
            st.id,
            st.tenant_id,
            st.task_type,
            st.title,
            st.message,
            st.action_url,
            st.recipient_emails,
            st.recipient_user_ids,
            st.recurrence_interval_seconds
        "#,
    )
    .fetch_all(&state.db)
    .await?;

    for (
        task_id,
        tenant_id,
        task_type,
        title,
        message,
        action_url,
        recipient_emails,
        recipient_user_ids,
        recurrence_sec,
    ) in due_tasks
    {
        // 1. Deliver live in-app SSE notifications to targeted user IDs
        for uid in &recipient_user_ids {
            insert_and_broadcast(
                state,
                tenant_id,
                *uid,
                &task_type,
                &title,
                &message,
                &action_url,
            )
            .await;
        }

        // 2. Deliver emails to explicit recipient addresses + users with email_enabled = TRUE
        let mut emails_to_send = recipient_emails;
        if !recipient_user_ids.is_empty() {
            if let Ok(pref_emails) = sqlx::query_scalar::<_, String>(
                r#"
                SELECT email
                FROM user_notification_preferences
                WHERE tenant_id = $1
                  AND user_id = ANY($2)
                  AND email_enabled = TRUE
                "#,
            )
            .bind(tenant_id)
            .bind(&recipient_user_ids)
            .fetch_all(&state.db)
            .await
            {
                for addr in pref_emails {
                    if !emails_to_send.contains(&addr) {
                        emails_to_send.push(addr);
                    }
                }
            }
        }

        let mut last_err: Option<String> = None;
        for email in &emails_to_send {
            if let Err(e) = state
                .mailer
                .send_notification_email(
                    email,
                    &title,
                    &title,
                    &message,
                    &action_path_or_default(&action_url),
                )
                .await
            {
                tracing::warn!("Failed sending scheduled email to {}: {}", email, e);
                last_err = Some(e);
            }
        }

        // 3. Complete one-time task or reschedule recurring task
        if let Some(interval_sec) = recurrence_sec.filter(|&s| s > 0) {
            sqlx::query(
                r#"
                UPDATE scheduled_tasks
                SET status = 'PENDING',
                    run_at = NOW() + ($2 || ' seconds')::INTERVAL,
                    executed_at = NOW(),
                    last_error = $3
                WHERE id = $1
                "#,
            )
            .bind(task_id)
            .bind(interval_sec.to_string())
            .bind(last_err)
            .execute(&state.db)
            .await?;
        } else {
            sqlx::query(
                r#"
                UPDATE scheduled_tasks
                SET status = 'COMPLETED',
                    executed_at = NOW(),
                    last_error = $2
                WHERE id = $1
                "#,
            )
            .bind(task_id)
            .bind(last_err)
            .execute(&state.db)
            .await?;
        }
    }

    Ok(())
}

fn action_path_or_default(path: &str) -> &str {
    if path.trim().is_empty() {
        "/dashboard"
    } else {
        path
    }
}
