CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

CREATE TABLE IF NOT EXISTS courses (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    status TEXT NOT NULL DEFAULT 'PUBLISHED',
    instructor_id UUID NOT NULL,
    is_published BOOLEAN NOT NULL DEFAULT FALSE,
    billing_type VARCHAR(24) NOT NULL DEFAULT 'FREE',       -- 'FREE', 'ONE_TIME', 'SUBSCRIPTION'
    billing_interval VARCHAR(24) NOT NULL DEFAULT '',       -- '', 'MONTHLY', 'QUARTERLY', 'SEMI_ANNUAL', 'YEARLY'
    price_cents BIGINT NOT NULL DEFAULT 0,
    currency VARCHAR(10) NOT NULL DEFAULT 'USD',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_courses_tenant ON courses(tenant_id);

CREATE TABLE IF NOT EXISTS modules (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    course_id UUID NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    order_index INT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_modules_course_order ON modules(course_id, order_index);

CREATE TABLE IF NOT EXISTS lessons (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    module_id UUID NOT NULL REFERENCES modules(id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    content_type VARCHAR(50) NOT NULL,
    media_id UUID,
    order_index INT NOT NULL,
    content_markdown TEXT NOT NULL DEFAULT '',
    attachments JSONB NOT NULL DEFAULT '[]'::jsonb,
    quiz_data JSONB NOT NULL DEFAULT '[]'::jsonb
);
CREATE INDEX IF NOT EXISTS idx_lessons_module_order ON lessons(module_id, order_index);

CREATE TABLE IF NOT EXISTS enrollments (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    course_id UUID NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
    student_name VARCHAR(255) NOT NULL DEFAULT '',
    student_email VARCHAR(320) NOT NULL DEFAULT '',
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    completion_pct NUMERIC(5,2) NOT NULL DEFAULT 0.00,
    due_date TIMESTAMPTZ,
    access_expires_at TIMESTAMPTZ,
    external_subscription_id VARCHAR(255) NOT NULL DEFAULT '',
    enrolled_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    UNIQUE(tenant_id, user_id, course_id)
);
CREATE INDEX IF NOT EXISTS idx_enrollments_user_tenant ON enrollments(tenant_id, user_id);

CREATE TABLE IF NOT EXISTS lesson_progress (
    enrollment_id UUID NOT NULL REFERENCES enrollments(id) ON DELETE CASCADE,
    lesson_id UUID NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
    is_completed BOOLEAN NOT NULL DEFAULT FALSE,
    quiz_score DOUBLE PRECISION,
    watch_time_seconds INT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (enrollment_id, lesson_id)
);

CREATE TABLE IF NOT EXISTS lesson_comments (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    lesson_id UUID NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
    parent_id UUID REFERENCES lesson_comments(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    author_name VARCHAR(255) NOT NULL,
    author_role VARCHAR(50) NOT NULL DEFAULT 'STUDENT',
    body TEXT NOT NULL,
    is_resolved BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_lesson_comments_lesson ON lesson_comments(lesson_id, created_at ASC);

CREATE TABLE IF NOT EXISTS office_hour_slots (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    course_id UUID NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
    instructor_id UUID NOT NULL,
    instructor_name VARCHAR(255) NOT NULL DEFAULT 'Instructor',
    starts_at TIMESTAMPTZ NOT NULL,
    ends_at TIMESTAMPTZ NOT NULL,
    notes TEXT NOT NULL DEFAULT '',
    hourly_rate_cents BIGINT NOT NULL DEFAULT 0,
    currency VARCHAR(10) NOT NULL DEFAULT 'USD',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_slot_time_order CHECK (ends_at > starts_at)
);

CREATE INDEX IF NOT EXISTS idx_office_hour_slots_course
    ON office_hour_slots(tenant_id, course_id, starts_at ASC);

CREATE TABLE IF NOT EXISTS office_hour_appointments (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    slot_id UUID NOT NULL REFERENCES office_hour_slots(id) ON DELETE CASCADE,
    student_id UUID NOT NULL,
    student_name VARCHAR(255) NOT NULL DEFAULT 'Student',
    student_email VARCHAR(320) NOT NULL DEFAULT '',
    agenda TEXT NOT NULL DEFAULT '',
    room_id VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'BOOKED', -- 'BOOKED', 'CANCELLED', 'COMPLETED'
    booked_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    cancelled_at TIMESTAMPTZ
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_active_appointment_per_slot
    ON office_hour_appointments(slot_id)
    WHERE status = 'BOOKED';

CREATE INDEX IF NOT EXISTS idx_office_hour_appointments_student
    ON office_hour_appointments(tenant_id, student_id, booked_at DESC);

CREATE TABLE IF NOT EXISTS payment_orders (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    user_id UUID NOT NULL,
    student_name VARCHAR(255) NOT NULL DEFAULT '',
    student_email VARCHAR(320) NOT NULL DEFAULT '',
    item_type VARCHAR(32) NOT NULL,               -- 'COURSE_ONE_TIME', 'COURSE_SUBSCRIPTION', 'OFFICE_HOUR_SLOT'
    course_id UUID REFERENCES courses(id) ON DELETE CASCADE,
    slot_id UUID REFERENCES office_hour_slots(id) ON DELETE CASCADE,
    billing_interval VARCHAR(24) NOT NULL DEFAULT '',
    amount_cents BIGINT NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'USD',
    provider VARCHAR(32) NOT NULL,                -- 'STRIPE', 'PAYPAL', 'GOOGLE_PAY', 'APPLE_PAY'
    provider_session_id VARCHAR(255) NOT NULL DEFAULT '',
    provider_subscription_id VARCHAR(255) NOT NULL DEFAULT '',
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING', -- 'PENDING', 'PAID', 'FAILED', 'REFUNDED'
    agenda TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    paid_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_payment_orders_user
    ON payment_orders(tenant_id, user_id, status, created_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS uq_payment_orders_provider_session
    ON payment_orders(provider, provider_session_id)
    WHERE provider_session_id <> '';

CREATE TABLE IF NOT EXISTS blog_posts (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    slug VARCHAR(255) NOT NULL,
    title VARCHAR(255) NOT NULL,
    summary TEXT NOT NULL DEFAULT '',
    content_markdown TEXT NOT NULL DEFAULT '',
    cover_image_url VARCHAR(512) NOT NULL DEFAULT '',
    video_media_id VARCHAR(128) NOT NULL DEFAULT '',
    video_url VARCHAR(512) NOT NULL DEFAULT '',
    attachments JSONB NOT NULL DEFAULT '[]'::jsonb,
    tags TEXT[] NOT NULL DEFAULT '{}',
    author_id UUID NOT NULL,
    author_name VARCHAR(255) NOT NULL DEFAULT 'Binaq Editorial',
    is_published BOOLEAN NOT NULL DEFAULT TRUE,
    reading_time_minutes INT NOT NULL DEFAULT 3,
    published_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (tenant_id, slug)
);

CREATE INDEX IF NOT EXISTS idx_blog_posts_published
    ON blog_posts(tenant_id, is_published, published_at DESC);

CREATE INDEX IF NOT EXISTS idx_blog_posts_tags
    ON blog_posts USING GIN(tags);

CREATE TABLE IF NOT EXISTS course_reviews (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    course_id UUID NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    reviewer_name VARCHAR(255) NOT NULL DEFAULT 'Learner',
    rating INT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (tenant_id, course_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_course_reviews_course
    ON course_reviews(tenant_id, course_id, created_at DESC);

CREATE TABLE IF NOT EXISTS quiz_attempts (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL,
    course_id UUID NOT NULL REFERENCES courses(id) ON DELETE CASCADE,
    lesson_id UUID NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    student_name VARCHAR(255) NOT NULL DEFAULT 'Learner',
    score_pct DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    status VARCHAR(32) NOT NULL DEFAULT 'GRADED', -- 'GRADED', 'NEEDS_REVIEW'
    answers_json JSONB NOT NULL DEFAULT '[]'::jsonb,
    instructor_feedback TEXT NOT NULL DEFAULT '',
    submitted_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    graded_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_quiz_attempts_lesson_user
    ON quiz_attempts(tenant_id, lesson_id, user_id, submitted_at DESC);
