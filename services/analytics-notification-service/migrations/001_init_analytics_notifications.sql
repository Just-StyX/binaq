CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

CREATE TABLE IF NOT EXISTS notifications (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    recipient_user_id UUID NOT NULL,
    event_type VARCHAR(80) NOT NULL,
    title VARCHAR(255) NOT NULL,
    message TEXT NOT NULL,
    action_url VARCHAR(512) NOT NULL DEFAULT '/dashboard',
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_notifications_recipient
    ON notifications(tenant_id, recipient_user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS learning_activity_events (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    course_id UUID,
    lesson_id UUID,
    event_type VARCHAR(80) NOT NULL,
    quiz_score DOUBLE PRECISION,
    watch_time_seconds INT NOT NULL DEFAULT 0,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_learning_activity_tenant_date
    ON learning_activity_events(tenant_id, occurred_at DESC);
