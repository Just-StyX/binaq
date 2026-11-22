CREATE TABLE IF NOT EXISTS user_notification_preferences (
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    email VARCHAR(320) NOT NULL,
    email_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    weekly_digest_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (tenant_id, user_id)
);

CREATE TABLE IF NOT EXISTS scheduled_tasks (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    course_id UUID,
    created_by_user_id UUID NOT NULL,
    task_type VARCHAR(64) NOT NULL,          -- 'LIVE_CLASS_REMINDER', 'COURSE_ANNOUNCEMENT', 'WEEKLY_DIGEST'
    title VARCHAR(255) NOT NULL,
    message TEXT NOT NULL,
    action_url VARCHAR(512) NOT NULL DEFAULT '/dashboard',
    recipient_emails TEXT[] NOT NULL DEFAULT '{}',
    recipient_user_ids UUID[] NOT NULL DEFAULT '{}',
    run_at TIMESTAMPTZ NOT NULL,
    recurrence_interval_seconds INT,         -- NULL = one-time task; e.g., 604800 = weekly
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING', -- 'PENDING', 'PROCESSING', 'COMPLETED', 'CANCELLED'
    last_error TEXT,
    executed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_scheduled_tasks_due
    ON scheduled_tasks(status, run_at ASC)
    WHERE status = 'PENDING';
