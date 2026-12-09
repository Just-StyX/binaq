-- ============================================================================
-- 1. SEED LMS CORE DATABASE (binaq_lms)
-- ============================================================================
\c binaq_lms;

DO $$
DECLARE
    v_tenant_id       UUID := '11111111-1111-1111-1111-111111111111';
    v_learner_id      UUID := '22222222-2222-2222-2222-222222222222';
    v_instructor_id   UUID := '33333333-3333-3333-3333-333333333333';
    -- Keycloak realm users from infra/keycloak/binaq-realm.json
    v_kc_john_id      UUID := 'bf7a47f3-b3a6-41e6-944f-36f137c0ddee';
    v_kc_sarah_id     UUID := '8443eeff-2fdf-45ba-8203-c83686da7b39';

    -- Courses (Free, One-Time Paid, Monthly, Quarterly, Semi-Annual, Yearly)
    v_course_1        UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1'; -- FREE
    v_course_2        UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa2'; -- FREE
    v_course_3        UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa3'; -- FREE
    v_course_4        UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa4'; -- ONE_TIME ($149.00)
    v_course_5        UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa5'; -- SUBSCRIPTION MONTHLY ($29.00/mo)
    v_course_6        UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa6'; -- SUBSCRIPTION QUARTERLY ($79.00/qtr)
    v_course_7        UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa7'; -- SUBSCRIPTION SEMI_ANNUAL ($139.00/6mo)
    v_course_8        UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa8'; -- SUBSCRIPTION YEARLY ($249.00/yr)

    -- Modules
    v_mod_1           UUID := 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb1';
    v_mod_2           UUID := 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb2';
    v_mod_4           UUID := 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb4';
    v_mod_5           UUID := 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb5';
    v_mod_6           UUID := 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb6';
    v_mod_7           UUID := 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb7';
    v_mod_8           UUID := 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb8';
BEGIN
    INSERT INTO courses (
        id, tenant_id, title, description, instructor_id, is_published,
        billing_type, billing_interval, price_cents, currency
    )
    VALUES
        (
            v_course_1, v_tenant_id,
            'Information Security & Zero-Trust Compliance',
            'Mandatory annual security training covering OAuth2, mTLS, and secret rotation.',
            v_kc_john_id, TRUE, 'FREE', '', 0, 'USD'
        ),
        (
            v_course_2, v_tenant_id,
            'Distributed Systems Architecture with Rust & Go',
            'Building low-latency gRPC microservices and event-driven workers.',
            v_kc_john_id, TRUE, 'FREE', '', 0, 'USD'
        ),
        (
            v_course_3, v_tenant_id,
            'Data Privacy & GDPR Fundamentals',
            'Core data protection rules for multi-tenant SaaS platforms.',
            v_instructor_id, TRUE, 'FREE', '', 0, 'USD'
        ),
        (
            v_course_4, v_tenant_id,
            'Production Kubernetes & Service Mesh Bootcamp',
            'Lifetime access to hands-on cluster hardening, eBPF networking, Envoy routing, and multi-region failover labs.',
            v_kc_john_id, TRUE, 'ONE_TIME', '', 14900, 'USD'
        ),
        (
            v_course_5, v_tenant_id,
            'Applied Machine Learning & Vector Search Lab',
            'Monthly membership with weekly live coding sessions, HNSW index benchmarks, and RAG evaluation notebooks.',
            v_kc_john_id, TRUE, 'SUBSCRIPTION', 'MONTHLY', 2900, 'USD'
        ),
        (
            v_course_6, v_tenant_id,
            'High-Frequency Systems Programming in Rust',
            'Quarterly cohort covering lock-free ring buffers, Tokio async internals, io_uring, and SIMD optimization.',
            v_kc_john_id, TRUE, 'SUBSCRIPTION', 'QUARTERLY', 7900, 'USD'
        ),
        (
            v_course_7, v_tenant_id,
            'Full-Stack Cloud Architect Track',
            '6-month intensive covering Spring WebFlux, Angular Signals, PostgreSQL partitioning, and OpenTelemetry tracing.',
            v_kc_john_id, TRUE, 'SUBSCRIPTION', 'SEMI_ANNUAL', 13900, 'USD'
        ),
        (
            v_course_8, v_tenant_id,
            'Binaq All-Access Engineering Fellowship',
            'Annual pass unlocking every flagship workshop, architecture review office hours, and certification exam.',
            v_kc_john_id, TRUE, 'SUBSCRIPTION', 'YEARLY', 24900, 'USD'
        )
    ON CONFLICT (id) DO UPDATE SET
        billing_type = EXCLUDED.billing_type,
        billing_interval = EXCLUDED.billing_interval,
        price_cents = EXCLUDED.price_cents,
        currency = EXCLUDED.currency;

    -- Modules
    INSERT INTO modules (id, course_id, title, order_index)
    VALUES
        (v_mod_1, v_course_1, 'Module 1: Identity & Edge Security', 1),
        (v_mod_2, v_course_2, 'Module 1: gRPC & Protobuf Foundations', 1),
        (v_mod_4, v_course_4, 'Module 1: Zero-Downtime Cluster Topology', 1),
        (v_mod_5, v_course_5, 'Module 1: Embeddings & Cosine Similarity', 1),
        (v_mod_6, v_course_6, 'Module 1: Ownership, Lifetimes & Pinning', 1),
        (v_mod_7, v_course_7, 'Module 1: Reactive Edge Gateways', 1),
        (v_mod_8, v_course_8, 'Module 1: Fellowship Orientation & Capstone', 1)
    ON CONFLICT (id) DO NOTHING;

    -- Lessons (with Markdown + Interactive Quizzes)
    INSERT INTO lessons (id, module_id, title, content_type, media_id, order_index, content_markdown, quiz_data)
    VALUES
        (
            'cccccccc-cccc-cccc-cccc-ccccccccccc1', v_mod_1,
            'BFF Pattern & Token Relay Explained', 'VIDEO', 'dddddddd-dddd-dddd-dddd-ddddddddddd1', 1,
            E'# Backend-For-Frontend (BFF) Security\n\nKeeping OAuth2 tokens in server-side Redis sessions prevents XSS token exfiltration.',
            '[]'::jsonb
        ),
        (
            'cccccccc-cccc-cccc-cccc-ccccccccccc2', v_mod_1,
            'Zero-Trust Knowledge Check', 'QUIZ', NULL, 2,
            'Verify your understanding of edge session isolation and mTLS.',
            '[{"id":"q-zt-1","prompt_markdown":"Where are OAuth2 access tokens stored in the Binaq BFF architecture?","question_type":"SINGLE_CHOICE","image_url":"","media_id":"","expected_answer":"","options":[{"id":"o1","text":"Server-side Redis session behind Edge Gateway","image_url":"","is_correct":true},{"id":"o2","text":"Browser localStorage","image_url":"","is_correct":false}]}]'::jsonb
        ),
        (
            'cccccccc-cccc-cccc-cccc-ccccccccccc3', v_mod_2,
            'HTTP/2 Multiplexing & Tonic Services', 'ARTICLE', NULL, 1,
            E'# Low-Latency RPCs\n\nProtobuf binary framing reduces payload overhead compared to verbose JSON REST payloads.',
            '[]'::jsonb
        ),
        (
            'cccccccc-cccc-cccc-cccc-ccccccccccc4', v_mod_4,
            'Multi-AZ Control Plane & Etcd Quorum', 'ARTICLE', NULL, 1,
            E'# Raft Quorum Math\n\nA cluster of N nodes tolerates f = floor((N - 1) / 2) simultaneous node failures.',
            '[]'::jsonb
        ),
        (
            'cccccccc-cccc-cccc-cccc-ccccccccccc5', v_mod_5,
            'Cosine Distance & HNSW Graph Navigation', 'QUIZ', NULL, 1,
            'Cosine similarity between query vector q and document d is sim(q, d) = (q · d) / (||q|| ||d||).',
            '[{"id":"q-vec-1","prompt_markdown":"What is the cosine similarity of two orthogonal vectors?","question_type":"SINGLE_CHOICE","image_url":"","media_id":"","expected_answer":"","options":[{"id":"v1","text":"0","image_url":"","is_correct":true},{"id":"v2","text":"1","image_url":"","is_correct":false}]}]'::jsonb
        ),
        (
            'cccccccc-cccc-cccc-cccc-ccccccccccc6', v_mod_6,
            'Zero-Copy Parsing & Pin<Box<T>>', 'ARTICLE', NULL, 1,
            E'# Self-Referential Futures\n\nUnderstanding why async state machines require Unpin or Pin<&mut Self> across .await points.',
            '[]'::jsonb
        ),
        (
            'cccccccc-cccc-cccc-cccc-ccccccccccc7', v_mod_7,
            'Backpressure with Project Reactor', 'ARTICLE', NULL, 1,
            E'# Non-Blocking Pipelines\n\nBounding concurrency with Schedulers.boundedElastic() protects blocking gRPC calls.',
            '[]'::jsonb
        ),
        (
            'cccccccc-cccc-cccc-cccc-ccccccccccc8', v_mod_8,
            'Capstone Architecture Blueprint', 'ARTICLE', NULL, 1,
            E'# Fellowship Capstone\n\nDesign and benchmark a multi-tenant distributed service with end-to-end OpenTelemetry traces.',
            '[]'::jsonb
        )
    ON CONFLICT (id) DO NOTHING;

    -- Enrollments:
    -- 1. Seed default learner + Keycloak users (john as auto-enrolled creator, sarah as student)
    INSERT INTO enrollments (tenant_id, user_id, course_id, status, completion_pct, due_date, access_expires_at)
    VALUES
        (v_tenant_id, v_learner_id, v_course_1, 'ACTIVE', 65.00, NOW() + INTERVAL '14 days', NULL),
        (v_tenant_id, v_learner_id, v_course_2, 'COMPLETED', 100.00, NOW() - INTERVAL '5 days', NULL),
        (v_tenant_id, v_learner_id, v_course_3, 'OVERDUE', 20.00, NOW() - INTERVAL '2 days', NULL),

        -- Instructor John auto-enrolled in all courses he created
        (v_tenant_id, v_kc_john_id, v_course_1, 'ACTIVE', 0.00, NULL, NULL),
        (v_tenant_id, v_kc_john_id, v_course_2, 'ACTIVE', 0.00, NULL, NULL),
        (v_tenant_id, v_kc_john_id, v_course_4, 'ACTIVE', 0.00, NULL, NULL),
        (v_tenant_id, v_kc_john_id, v_course_5, 'ACTIVE', 0.00, NULL, NULL),
        (v_tenant_id, v_kc_john_id, v_course_6, 'ACTIVE', 0.00, NULL, NULL),
        (v_tenant_id, v_kc_john_id, v_course_7, 'ACTIVE', 0.00, NULL, NULL),
        (v_tenant_id, v_kc_john_id, v_course_8, 'ACTIVE', 0.00, NULL, NULL),

        -- Student Sarah: enrolled in Free Course 1 + Active Monthly Subscription on Course 5
        -- (Courses 4, 6, 7, 8 remain unpurchased so Sarah can test One-Time & Subscription Checkout!)
        (v_tenant_id, v_kc_sarah_id, v_course_1, 'ACTIVE', 50.00, NOW() + INTERVAL '21 days', NULL),
        (v_tenant_id, v_kc_sarah_id, v_course_5, 'ACTIVE', 0.00, NULL, NOW() + INTERVAL '28 days')
    ON CONFLICT (tenant_id, user_id, course_id) DO NOTHING;

    -- Sample Verified Course Reviews
    INSERT INTO course_reviews (id, tenant_id, course_id, user_id, reviewer_name, rating, comment)
    VALUES
        ('dddddddd-1111-1111-1111-111111111111', v_tenant_id, v_course_1, v_kc_sarah_id, 'Sarah Doe', 5, 'Crystal-clear breakdown of BFF session security and Keycloak OIDC token relay.'),
        ('dddddddd-2222-2222-2222-222222222222', v_tenant_id, v_course_5, v_kc_sarah_id, 'Sarah Doe', 5, 'The pgvector cosine similarity labs and monthly live Q&A sessions are worth every penny.')
    ON CONFLICT (tenant_id, course_id, user_id) DO NOTHING;

    -- Sample Office Hour Slots (Free + Paid Hourly Rates)
    INSERT INTO office_hour_slots (
        id, tenant_id, course_id, instructor_id, instructor_name,
        starts_at, ends_at, notes, hourly_rate_cents, currency
    )
    VALUES
        (
            'eeeeeeee-1111-1111-1111-111111111111', v_tenant_id, v_course_1,
            v_kc_john_id, 'John Doe',
            NOW() + INTERVAL '1 day', NOW() + INTERVAL '1 day 30 minutes',
            'Free 30-min Q&A on OAuth2 & Keycloak realm setup',
            0, 'USD'
        ),
        (
            'eeeeeeee-2222-2222-2222-222222222222', v_tenant_id, v_course_4,
            v_kc_john_id, 'John Doe',
            NOW() + INTERVAL '2 days', NOW() + INTERVAL '2 days 30 minutes',
            '1-on-1 Kubernetes Architecture & Helm Review ($80/hr -> $40 for 30 min)',
            8000, 'USD'
        ),
        (
            'eeeeeeee-3333-3333-3333-333333333333', v_tenant_id, v_course_6,
            v_kc_john_id, 'John Doe',
            NOW() + INTERVAL '3 days', NOW() + INTERVAL '3 days 45 minutes',
            'Deep Rust Async & Memory Profiling Pairing ($120/hr -> $90 for 45 min)',
            12000, 'USD'
        )
    ON CONFLICT (id) DO NOTHING;
END $$;

-- ============================================================================
-- 2. SEED LXP OVERLAY DATABASE (binaq_lxp + pgvector)
-- ============================================================================
\c binaq_lxp;

DO $$
DECLARE
    v_tenant_id    UUID := '11111111-1111-1111-1111-111111111111';
    v_learner_id   UUID := '22222222-2222-2222-2222-222222222222';
    v_kc_sarah_id  UUID := '8443eeff-2fdf-45ba-8203-c83686da7b39';
    v_skill_rust   UUID := 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee1';
    v_skill_ai     UUID := 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee2';
    v_skill_sec    UUID := 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee3';
    v_skill_k8s    UUID := 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee4';
    v_item_1       UUID := 'ffffffff-ffff-ffff-ffff-fffffffffff1';
    v_item_2       UUID := 'ffffffff-ffff-ffff-ffff-fffffffffff2';
    v_item_3       UUID := 'ffffffff-ffff-ffff-ffff-fffffffffff3';
    v_item_4       UUID := 'ffffffff-ffff-ffff-ffff-fffffffffff4';
    v_item_5       UUID := 'ffffffff-ffff-ffff-ffff-fffffffffff5';
    -- Generate valid 1536-dim unit vectors for cosine similarity ranking
    v_user_vec     vector(1536);
    v_vec_high     vector(1536);
    v_vec_med      vector(1536);
    v_vec_low      vector(1536);
BEGIN
    SELECT ('[' || array_to_string(ARRAY(SELECT CASE WHEN i = 1 THEN '0.95' WHEN i = 2 THEN '0.30' ELSE '0.01' END FROM generate_series(1, 1536) i), ',') || ']')::vector INTO v_user_vec;
    SELECT ('[' || array_to_string(ARRAY(SELECT CASE WHEN i = 1 THEN '0.94' WHEN i = 2 THEN '0.32' ELSE '0.01' END FROM generate_series(1, 1536) i), ',') || ']')::vector INTO v_vec_high;
    SELECT ('[' || array_to_string(ARRAY(SELECT CASE WHEN i = 1 THEN '0.70' WHEN i = 2 THEN '0.70' ELSE '0.01' END FROM generate_series(1, 1536) i), ',') || ']')::vector INTO v_vec_med;
    SELECT ('[' || array_to_string(ARRAY(SELECT CASE WHEN i = 1 THEN '0.20' WHEN i = 2 THEN '0.95' ELSE '0.01' END FROM generate_series(1, 1536) i), ',') || ']')::vector INTO v_vec_low;

    INSERT INTO skills (id, tenant_id, name, category)
    VALUES
        (v_skill_rust, v_tenant_id, 'Rust', 'Systems Engineering'),
        (v_skill_ai, v_tenant_id, 'Vector Search', 'AI & Data'),
        (v_skill_sec, v_tenant_id, 'Cloud Security', 'Security'),
        (v_skill_k8s, v_tenant_id, 'Kubernetes', 'Cloud Infrastructure')
    ON CONFLICT (tenant_id, name) DO NOTHING;

    INSERT INTO learner_profiles (user_id, tenant_id, interest_embedding)
    VALUES
        (v_learner_id, v_tenant_id, v_user_vec),
        (v_kc_sarah_id, v_tenant_id, v_user_vec)
    ON CONFLICT (user_id) DO UPDATE SET interest_embedding = EXCLUDED.interest_embedding;

    INSERT INTO learning_items (id, tenant_id, title, summary, source_type, external_url, lms_course_id, embedding)
    VALUES
        (v_item_1, v_tenant_id, 'Async Rust & Tonic gRPC Performance Tuning', 'Deep dive into zero-copy protobuf serialization and Tokio task scheduling.', 'EXTERNAL_ARTICLE', 'https://tokio.rs', NULL, v_vec_high),
        (v_item_2, v_tenant_id, 'Scaling HNSW Indexes in PostgreSQL pgvector', 'Choosing m and ef_construction parameters for multi-tenant semantic search.', 'VIDEO', NULL, NULL, v_vec_med),
        (v_item_3, v_tenant_id, 'WebRTC SFU Internals with Pion in Go', 'How Selective Forwarding Units route RTP packets without transcoding.', 'EXTERNAL_ARTICLE', 'https://github.com', NULL, v_vec_low),
        (v_item_4, v_tenant_id, 'Production Kubernetes & Service Mesh Bootcamp', 'Hands-on cluster hardening, eBPF networking, Envoy routing, and multi-region failover labs.', 'LMS_COURSE', NULL, 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa4', v_vec_high),
        (v_item_5, v_tenant_id, 'Applied Machine Learning & Vector Search Lab', 'Monthly membership with weekly live coding sessions and HNSW index benchmarks.', 'LMS_COURSE', NULL, 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa5', v_vec_med)
    ON CONFLICT (id) DO NOTHING;

    INSERT INTO item_skills (learning_item_id, skill_id)
    VALUES
        (v_item_1, v_skill_rust),
        (v_item_2, v_skill_ai),
        (v_item_3, v_skill_rust),
        (v_item_3, v_skill_sec),
        (v_item_4, v_skill_k8s),
        (v_item_4, v_skill_sec),
        (v_item_5, v_skill_ai)
    ON CONFLICT DO NOTHING;
END $$;

