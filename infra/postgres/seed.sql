-- ============================================================================
-- 1. SEED LMS CORE DATABASE (binaq_lms)
-- ============================================================================
\c binaq_lms;

DO $$
DECLARE
    v_tenant_id     UUID := '11111111-1111-1111-1111-111111111111';
    v_learner_id    UUID := '22222222-2222-2222-2222-222222222222';
    v_instructor_id UUID := '33333333-3333-3333-3333-333333333333';
    v_course_1      UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa1';
    v_course_2      UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa2';
    v_course_3      UUID := 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa3';
    v_mod_1         UUID := 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbb1';
BEGIN
    INSERT INTO courses (id, tenant_id, title, description, instructor_id, is_published)
    VALUES
        (v_course_1, v_tenant_id, 'Information Security & Zero-Trust Compliance', 'Mandatory annual security training covering OAuth2, mTLS, and secret rotation.', v_instructor_id, TRUE),
        (v_course_2, v_tenant_id, 'Distributed Systems Architecture with Rust & Go', 'Building low-latency gRPC microservices and event-driven workers.', v_instructor_id, TRUE),
        (v_course_3, v_tenant_id, 'Data Privacy & GDPR Fundamentals', 'Core data protection rules for multi-tenant SaaS platforms.', v_instructor_id, TRUE)
    ON CONFLICT (id) DO NOTHING;

    INSERT INTO modules (id, course_id, title, order_index)
    VALUES (v_mod_1, v_course_1, 'Module 1: Identity & Edge Security', 1)
    ON CONFLICT (id) DO NOTHING;

    INSERT INTO lessons (id, module_id, title, content_type, media_id, order_index)
    VALUES
        ('cccccccc-cccc-cccc-cccc-ccccccccccc1', v_mod_1, 'BFF Pattern & Token Relay Explained', 'VIDEO', 'dddddddd-dddd-dddd-dddd-ddddddddddd1', 1),
        ('cccccccc-cccc-cccc-cccc-ccccccccccc2', v_mod_1, 'Zero-Trust Knowledge Check', 'QUIZ', NULL, 2)
    ON CONFLICT (id) DO NOTHING;

    INSERT INTO enrollments (tenant_id, user_id, course_id, status, completion_pct, due_date)
    VALUES
        (v_tenant_id, v_learner_id, v_course_1, 'ACTIVE', 65.00, NOW() + INTERVAL '14 days'),
        (v_tenant_id, v_learner_id, v_course_2, 'COMPLETED', 100.00, NOW() - INTERVAL '5 days'),
        (v_tenant_id, v_learner_id, v_course_3, 'OVERDUE', 20.00, NOW() - INTERVAL '2 days')
    ON CONFLICT (tenant_id, user_id, course_id) DO NOTHING;
END $$;

-- ============================================================================
-- 2. SEED LXP OVERLAY DATABASE (binaq_lxp + pgvector)
-- ============================================================================
\c binaq_lxp;

DO $$
DECLARE
    v_tenant_id  UUID := '11111111-1111-1111-1111-111111111111';
    v_learner_id UUID := '22222222-2222-2222-2222-222222222222';
    v_skill_rust UUID := 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee1';
    v_skill_ai   UUID := 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee2';
    v_skill_sec  UUID := 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeee3';
    v_item_1     UUID := 'ffffffff-ffff-ffff-ffff-fffffffffff1';
    v_item_2     UUID := 'ffffffff-ffff-ffff-ffff-fffffffffff2';
    v_item_3     UUID := 'ffffffff-ffff-ffff-ffff-fffffffffff3';
    -- Generate valid 1536-dim unit vectors for cosine similarity ranking
    v_user_vec   vector(1536);
    v_vec_high   vector(1536);
    v_vec_med    vector(1536);
    v_vec_low    vector(1536);
BEGIN
    SELECT ('[' || array_to_string(ARRAY(SELECT CASE WHEN i = 1 THEN '0.95' WHEN i = 2 THEN '0.30' ELSE '0.01' END FROM generate_series(1, 1536) i), ',') || ']')::vector INTO v_user_vec;
    SELECT ('[' || array_to_string(ARRAY(SELECT CASE WHEN i = 1 THEN '0.94' WHEN i = 2 THEN '0.32' ELSE '0.01' END FROM generate_series(1, 1536) i), ',') || ']')::vector INTO v_vec_high;
    SELECT ('[' || array_to_string(ARRAY(SELECT CASE WHEN i = 1 THEN '0.70' WHEN i = 2 THEN '0.70' ELSE '0.01' END FROM generate_series(1, 1536) i), ',') || ']')::vector INTO v_vec_med;
    SELECT ('[' || array_to_string(ARRAY(SELECT CASE WHEN i = 1 THEN '0.20' WHEN i = 2 THEN '0.95' ELSE '0.01' END FROM generate_series(1, 1536) i), ',') || ']')::vector INTO v_vec_low;

    INSERT INTO skills (id, tenant_id, name, category)
    VALUES
        (v_skill_rust, v_tenant_id, 'Rust', 'Systems Engineering'),
        (v_skill_ai, v_tenant_id, 'Vector Search', 'AI & Data'),
        (v_skill_sec, v_tenant_id, 'Cloud Security', 'Security')
    ON CONFLICT (tenant_id, name) DO NOTHING;

    INSERT INTO learner_profiles (user_id, tenant_id, interest_embedding)
    VALUES (v_learner_id, v_tenant_id, v_user_vec)
    ON CONFLICT (user_id) DO UPDATE SET interest_embedding = EXCLUDED.interest_embedding;

    INSERT INTO learning_items (id, tenant_id, title, summary, source_type, external_url, embedding)
    VALUES
        (v_item_1, v_tenant_id, 'Async Rust & Tonic gRPC Performance Tuning', 'Deep dive into zero-copy protobuf serialization and Tokio task scheduling.', 'EXTERNAL_ARTICLE', 'https://tokio.rs', v_vec_high),
        (v_item_2, v_tenant_id, 'Scaling HNSW Indexes in PostgreSQL pgvector', 'Choosing m and ef_construction parameters for multi-tenant semantic search.', 'VIDEO', NULL, v_vec_med),
        (v_item_3, v_tenant_id, 'WebRTC SFU Internals with Pion in Go', 'How Selective Forwarding Units route RTP packets without transcoding.', 'EXTERNAL_ARTICLE', 'https://github.com', v_vec_low)
    ON CONFLICT (id) DO NOTHING;

    INSERT INTO item_skills (learning_item_id, skill_id)
    VALUES
        (v_item_1, v_skill_rust),
        (v_item_2, v_skill_ai),
        (v_item_3, v_skill_rust),
        (v_item_3, v_skill_sec)
    ON CONFLICT DO NOTHING;
END $$;
