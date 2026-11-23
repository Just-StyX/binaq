#!/usr/bin/env bash
set -euo pipefail

if [[ -z "${CLIENT_SECRET:-}" && -f .env.test ]]; then
  set -a
  source .env.test
  set +a
fi

BASE_URL="${BASE_URL:-http://localhost}"
KC_TOKEN_URL="${KC_TOKEN_URL:-http://localhost/auth/realms/binaq/protocol/openid-connect/token}"
CLIENT_ID="${CLIENT_ID:-binaq}"
CLIENT_SECRET="${CLIENT_SECRET:?CLIENT_SECRET must be set in the environment or .env.test}"

INSTRUCTOR_USER="${INSTRUCTOR_USER:-john}"
INSTRUCTOR_PASS="${INSTRUCTOR_PASS:-password}"
STUDENT_USER="${STUDENT_USER:-sarah}"
STUDENT_PASS="${STUDENT_PASS:-password}"

INST_COOKIES=$(mktemp)
STUD_COOKIES=$(mktemp)
trap 'rm -f "${INST_COOKIES}" "${STUD_COOKIES}"' EXIT

echo "=================================================="
echo " Binaq Polyglot Stack End-to-End Smoke Test"
echo "=================================================="

# 1. Public Frontend & Gateway Health Checks
echo "[1/15] Checking public landing page & edge-gateway..."
curl -fsS "${BASE_URL}/" | grep -qi "binaq" || { echo "  -> FAIL: Landing page unreachable"; exit 1; }
curl -fsS "${BASE_URL}/api/me" | grep -q '"isAuthenticated"' || { echo "  -> FAIL: edge-gateway /api/me unreachable"; exit 1; }
echo "  -> OK: Landing page & edge-gateway UP"

# 2. Obtain Keycloak JWTs & BFF XSRF-TOKEN Cookies
echo "[2/15] Fetching Keycloak OIDC tokens & XSRF-TOKEN cookies..."
get_token() {
  local user="$1"
  local pass="$2"
  curl -fsS -X POST "${KC_TOKEN_URL}" \
    -H "Content-Type: application/x-www-form-urlencoded" \
    -d "grant_type=password" \
    -d "client_id=${CLIENT_ID}" \
    -d "client_secret=${CLIENT_SECRET}" \
    -d "username=${user}" \
    -d "password=${pass}" | python3 -c "import sys,json; print(json.load(sys.stdin)['access_token'])"
}

fetch_xsrf() {
  local token="$1"
  local cookie_file="$2"
  curl -fsS -c "${cookie_file}" -H "Authorization: Bearer ${token}" "${BASE_URL}/api/me" > /dev/null
  awk '/XSRF-TOKEN/ {print $7}' "${cookie_file}" | tail -n 1
}

INST_TOKEN=$(get_token "${INSTRUCTOR_USER}" "${INSTRUCTOR_PASS}")
STUD_TOKEN=$(get_token "${STUDENT_USER}" "${STUDENT_PASS}")
INST_XSRF=$(fetch_xsrf "${INST_TOKEN}" "${INST_COOKIES}")
STUD_XSRF=$(fetch_xsrf "${STUD_TOKEN}" "${STUD_COOKIES}")

if [[ -z "${INST_XSRF}" || -z "${STUD_XSRF}" ]]; then
  echo "  -> FAIL: Did not receive XSRF-TOKEN cookie from edge-gateway"
  exit 1
fi
echo "  -> OK: Tokens & XSRF cookies acquired for ${INSTRUCTOR_USER} and ${STUDENT_USER}"

# 3. Verify RBAC Enforcement (Student blocked from creating courses with 403)
echo "[3/15] Verifying @PreAuthorize RBAC boundary (Student POST /courses -> 403)..."
HTTP_STATUS=$(curl -s -o /dev/null -w "%{http_code}" -X POST "${BASE_URL}/api/v1/courses" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{"title":"Unauthorized Course","description":"Should fail","autoEnrollCreator":true}')

if [[ "${HTTP_STATUS}" != "403" ]]; then
  echo "  -> FAIL: Expected 403 Forbidden for student, got ${HTTP_STATUS}"
  exit 1
fi
echo "  -> OK: Student blocked with 403 Forbidden (CSRF passed, RBAC enforced)"

# 4. Instructor Creates Course & Rich Lesson + Quiz
echo "[4/15] Creating test course and rich lesson as ${INSTRUCTOR_USER}..."
COURSE_ID=$(curl -fsS -X POST "${BASE_URL}/api/v1/courses" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{"title":"Smoke Test Systems Course","description":"Automated verification","autoEnrollCreator":true}' \
  | python3 -c "import sys,json; print(json.load(sys.stdin)['courseId'])")

LESSON_ID=$(curl -fsS -X POST "${BASE_URL}/api/v1/courses/${COURSE_ID}/lessons" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{
    "moduleTitle":"Module 1",
    "title":"Smoke Test Lesson",
    "contentType":"QUIZ",
    "contentMarkdown":"# E2E Verification\n$$E = mc^2$$",
    "attachments":[],
    "quizQuestions":[{
      "promptMarkdown":"2 + 2 = ?",
      "questionType":"SINGLE_CHOICE",
      "options":[{"text":"4","isCorrect":true},{"text":"5","isCorrect":false}]
    }]
  }' | python3 -c "import sys,json; print(json.load(sys.stdin)['lessonId'])")
echo "  -> OK: Created Course (${COURSE_ID}) & Lesson (${LESSON_ID})"

# 5. Student Enrolls, Completes Lesson with Quiz Score & Watch Time
echo "[5/15] Enrolling ${STUDENT_USER}, submitting quiz score & watch time..."
curl -fsS -X POST "${BASE_URL}/api/v1/courses/${COURSE_ID}/enroll" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" > /dev/null

curl -fsS -X POST "${BASE_URL}/api/v1/courses/${COURSE_ID}/lessons/${LESSON_ID}/progress" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{"completed":true,"quizScore":100.0,"watchTimeSeconds":120}' > /dev/null
echo "  -> OK: Progress, quiz score (100%), and watch time (120s) recorded"

# 6. Verify Q&A Discussion Thread & PDF Certificate Generation
echo "[6/15] Testing Lesson Q&A comments and PDF certificate download..."
curl -fsS -X POST "${BASE_URL}/api/v1/courses/${COURSE_ID}/lessons/${LESSON_ID}/comments" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{"parentId":"","body":"Automated smoke test question!"}' > /dev/null

CERT_MAGIC=$(curl -fsS "${BASE_URL}/api/v1/courses/${COURSE_ID}/certificate" \
  -H "Authorization: Bearer ${STUD_TOKEN}" | head -c 5)

if [[ "${CERT_MAGIC}" != "%PDF-" ]]; then
  echo "  -> FAIL: Expected %PDF- header, got '${CERT_MAGIC}'"
  exit 1
fi
echo "  -> OK: Q&A comment posted & valid PDF certificate generated"

# 7. Verify Instructor Gradebook, Learner Performance & LXP Dashboard
echo "[7/15] Verifying Instructor Gradebook, Student Performance & LXP Dashboard..."
curl -fsS "${BASE_URL}/api/v1/courses/${COURSE_ID}/gradebook" \
  -H "Authorization: Bearer ${INST_TOKEN}" | grep -q '"totalEnrolled"'
curl -fsS "${BASE_URL}/api/v1/courses/me/performance" \
  -H "Authorization: Bearer ${STUD_TOKEN}" | grep -q '"overallQuizAverage"'
curl -fsS "${BASE_URL}/api/v1/dashboard?page=0&size=5" \
  -H "Authorization: Bearer ${STUD_TOKEN}" > /dev/null
echo "  -> OK: Gradebook, Learner Performance & LXP Dashboard verified"

# 8. Verify Rust Analytics & Notification Service (RabbitMQ Consumption, Notifications & RBAC)
echo "[8/15] Verifying Rust Analytics & Notification Service..."
sleep 1
curl -fsS "${BASE_URL}/api/v1/notifications?limit=10" \
  -H "Authorization: Bearer ${STUD_TOKEN}" | grep -q '"Course Completed!"'

curl -fsS -X PUT "${BASE_URL}/api/v1/notifications/read-all" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" > /dev/null

ANALYTICS_STATUS=$(curl -s -o /dev/null -w "%{http_code}" "${BASE_URL}/api/v1/analytics/overview?days=14" \
  -H "Authorization: Bearer ${STUD_TOKEN}")
if [[ "${ANALYTICS_STATUS}" != "403" ]]; then
  echo "  -> FAIL: Expected 403 Forbidden for student on /analytics/overview, got ${ANALYTICS_STATUS}"
  exit 1
fi

curl -fsS "${BASE_URL}/api/v1/analytics/overview?days=14" \
  -H "Authorization: Bearer ${INST_TOKEN}" | grep -q '"totalLessonsCompleted"'
echo "  -> OK: Notifications consumed from RabbitMQ, mark-all-read & Cohort Analytics verified"

# 9. Verify Go Media Server WebSocket Signaling Upgrade & Cleanup
echo "[9/15] Verifying Go media-server WebSocket upgrade & cleaning up test course..."
WS_STATUS=$(curl -s --max-time 2 -o /dev/null -w "%{http_code}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "Connection: Upgrade" \
  -H "Upgrade: websocket" \
  -H "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==" \
  -H "Sec-WebSocket-Version: 13" \
  "${BASE_URL}/ws/live?session_id=smoke-room" || true)

if [[ "${WS_STATUS}" != "101" ]]; then
  echo "  -> FAIL: Expected 101 Switching Protocols from Go WebRTC SFU, got ${WS_STATUS}"
  exit 1
fi

# curl -fsS -X DELETE "${BASE_URL}/api/v1/courses/${COURSE_ID}" \
#   -b "${INST_COOKIES}" \
#   -H "Authorization: Bearer ${INST_TOKEN}" \
#   -H "X-XSRF-TOKEN: ${INST_XSRF}" > /dev/null
# echo "  -> OK: WebSocket signaling upgraded (101) & test course cleaned up"

# 9. Verify Email Preferences, Scheduled Reminders & Mailpit Delivery
echo "[10/15] Verifying Email Preferences, Task Scheduling & Mailpit SMTP delivery..."
curl -fsS -X PUT "${BASE_URL}/api/v1/notifications/preferences" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{"emailEnabled":true,"weeklyDigestEnabled":true}' > /dev/null

PAST_ISO=$(python3 -c "from datetime import datetime, timezone, timedelta; print((datetime.now(timezone.utc) - timedelta(seconds=5)).strftime('%Y-%m-%dT%H:%M:%SZ'))")
FUTURE_ISO=$(python3 -c "from datetime import datetime, timezone, timedelta; print((datetime.now(timezone.utc) + timedelta(hours=2)).strftime('%Y-%m-%dT%H:%M:%SZ'))")

curl -fsS -X POST "${BASE_URL}/api/v1/notifications/schedules" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" \
  -H "Content-Type: application/json" \
  -d "{
    \"courseId\":\"${COURSE_ID}\",
    \"taskType\":\"LIVE_CLASS_REMINDER\",
    \"title\":\"Smoke Test Live Session Reminder\",
    \"message\":\"Automated reminder test\",
    \"actionUrl\":\"/live/course-${COURSE_ID}\",
    \"recipientEmails\":[\"smoke-recipient@binaq.local\"],
    \"recipientUserIds\":[],
    \"runAtIso\":\"${PAST_ISO}\",
    \"recurrenceIntervalSeconds\":0
  }" > /dev/null

FUTURE_TASK_ID=$(curl -fsS -X POST "${BASE_URL}/api/v1/notifications/schedules" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" \
  -H "Content-Type: application/json" \
  -d "{
    \"courseId\":\"${COURSE_ID}\",
    \"taskType\":\"COURSE_ANNOUNCEMENT\",
    \"title\":\"Future Cancellable Reminder\",
    \"message\":\"Will be cancelled\",
    \"actionUrl\":\"/courses/${COURSE_ID}\",
    \"recipientEmails\":[\"smoke-recipient@binaq.local\"],
    \"recipientUserIds\":[],
    \"runAtIso\":\"${FUTURE_ISO}\",
    \"recurrenceIntervalSeconds\":0
  }" | python3 -c "import sys,json; print(json.load(sys.stdin)['id'])")

curl -fsS -X DELETE "${BASE_URL}/api/v1/notifications/schedules/${FUTURE_TASK_ID}" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" > /dev/null

MAILPIT_OK=0
for i in $(seq 1 9); do
  if curl -fsS "http://localhost:8025/api/v1/messages" | grep -q "Smoke Test Live Session Reminder"; then
    MAILPIT_OK=1
    break
  fi
  sleep 2
done

if [[ "${MAILPIT_OK}" != "1" ]]; then
  echo "  -> FAIL: Scheduled email did not arrive in Mailpit within 18s"
  exit 1
fi
echo "  -> OK: Email preferences saved, scheduler executed due task, Mailpit received email & future task cancelled"

# 10. Verify 1-on-1 Office Hours Slot Creation, Booking, Double-Book Conflict & Cancellation
echo "[11/15] Verifying 1-on-1 Office Hours booking & conflict protection..."
SLOT_START=$(python3 -c "from datetime import datetime, timezone, timedelta; print((datetime.now(timezone.utc) + timedelta(hours=4)).strftime('%Y-%m-%dT%H:%M:%SZ'))")
SLOT_END=$(python3 -c "from datetime import datetime, timezone, timedelta; print((datetime.now(timezone.utc) + timedelta(hours=4, minutes=30)).strftime('%Y-%m-%dT%H:%M:%SZ'))")

SLOT_ID=$(curl -fsS -X POST "${BASE_URL}/api/v1/courses/${COURSE_ID}/office-hours" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" \
  -H "Content-Type: application/json" \
  -d "{\"startsAtIso\":\"${SLOT_START}\",\"endsAtIso\":\"${SLOT_END}\",\"notes\":\"Smoke test office hours\"}" \
  | python3 -c "import sys,json; print(json.load(sys.stdin)['id'])")

APPT_ID=$(curl -fsS -X POST "${BASE_URL}/api/v1/courses/${COURSE_ID}/office-hours/${SLOT_ID}/book" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{"agenda":"Review distributed consensus"}' \
  | python3 -c "import sys,json; print(json.load(sys.stdin)['id'])")

CONFLICT_STATUS=$(curl -s -o /dev/null -w "%{http_code}" -X POST "${BASE_URL}/api/v1/courses/${COURSE_ID}/office-hours/${SLOT_ID}/book" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{"agenda":"Duplicate booking"}')

if [[ "${CONFLICT_STATUS}" != "409" ]]; then
  echo "  -> FAIL: Expected 409 Conflict on duplicate slot booking, got ${CONFLICT_STATUS}"
  exit 1
fi

curl -fsS -X DELETE "${BASE_URL}/api/v1/courses/${COURSE_ID}/office-hours/appointments/${APPT_ID}" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" > /dev/null
echo "  -> OK: Office hours slot created, booked, double-book blocked (409) & cancelled"

# 11. Verify Go Media Server WebSocket Signaling Upgrade & Final Cleanup
echo "[12/15] Verifying Go media-server WebSocket upgrade & cleaning up test course..."
WS_STATUS=$(curl -s --max-time 2 -o /dev/null -w "%{http_code}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "Connection: Upgrade" \
  -H "Upgrade: websocket" \
  -H "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==" \
  -H "Sec-WebSocket-Version: 13" \
  "${BASE_URL}/ws/live?session_id=smoke-room" || true)

if [[ "${WS_STATUS}" != "101" ]]; then
  echo "  -> FAIL: Expected 101 Switching Protocols from Go WebRTC SFU, got ${WS_STATUS}"
  exit 1
fi

curl -fsS -X DELETE "${BASE_URL}/api/v1/courses/${COURSE_ID}" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" > /dev/null
echo "  -> OK: WebSocket signaling upgraded (101) & test course cleaned up"

# 12. Verify Public & Authorable Blog CRUD (RBAC, Public Unauthenticated Read, Update & Delete)
echo "[13/15] Verifying Blog authoring, public unauthenticated read, update & delete..."

# 11a. Student blocked from creating a blog post (403)
BLOG_RBAC_STATUS=$(curl -s -o /dev/null -w "%{http_code}" -X POST "${BASE_URL}/api/v1/blog" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{"title":"Unauthorized Post","contentMarkdown":"Should fail","isPublished":true}')

if [[ "${BLOG_RBAC_STATUS}" != "403" ]]; then
  echo "  -> FAIL: Expected 403 Forbidden for student on POST /blog, got ${BLOG_RBAC_STATUS}"
  exit 1
fi

# 11b. Instructor publishes a rich blog article
BLOG_RES=$(curl -fsS -X POST "${BASE_URL}/api/v1/blog" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{
    "title":"Smoke Test Zeta Article",
    "slug":"smoke-test-zeta-article",
    "summary":"Automated smoke test article",
    "contentMarkdown":"# Zeta Proof\n$$\\zeta(s) = \\sum_{n=1}^{\\infty} n^{-s}$$",
    "tags":["Mathematics","SmokeTest"],
    "isPublished":true
  }')

BLOG_ID=$(echo "${BLOG_RES}" | python3 -c "import sys,json; print(json.load(sys.stdin)['id'])")
BLOG_SLUG=$(echo "${BLOG_RES}" | python3 -c "import sys,json; print(json.load(sys.stdin)['slug'])")

# 11c. Unauthenticated guest reads the published blog index & article by slug
curl -fsS "${BASE_URL}/api/v1/public/blog" | grep -q "${BLOG_SLUG}"
curl -fsS "${BASE_URL}/api/v1/public/blog/${BLOG_SLUG}" | grep -q "Smoke Test Zeta Article"

# 11d. Instructor updates and deletes the test article
curl -fsS -X PUT "${BASE_URL}/api/v1/blog/${BLOG_ID}" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{
    "title":"Smoke Test Zeta Article (Updated)",
    "slug":"smoke-test-zeta-article",
    "summary":"Updated summary",
    "contentMarkdown":"# Updated Body",
    "tags":["Mathematics"],
    "isPublished":true
  }' | grep -q "Updated"

curl -fsS -X DELETE "${BASE_URL}/api/v1/blog/${BLOG_ID}" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" > /dev/null

echo "  -> OK: Blog RBAC, public guest read, update & delete verified"

# 11. Verify Public & Authorable Blog CRUD (RBAC, Public Guest Read, Update & Delete)
echo "[14/15] Verifying Blog authoring, public unauthenticated read, update & delete..."

# 11a. Student blocked from creating a blog post (403)
BLOG_RBAC_STATUS=$(curl -s -o /dev/null -w "%{http_code}" -X POST "${BASE_URL}/api/v1/blog" \
  -b "${STUD_COOKIES}" \
  -H "Authorization: Bearer ${STUD_TOKEN}" \
  -H "X-XSRF-TOKEN: ${STUD_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{"title":"Unauthorized Post","contentMarkdown":"Should fail","isPublished":true}')

if [[ "${BLOG_RBAC_STATUS}" != "403" ]]; then
  echo "  -> FAIL: Expected 403 Forbidden for student on POST /blog, got ${BLOG_RBAC_STATUS}"
  exit 1
fi

# 11b. Instructor publishes a rich blog article
BLOG_RES=$(curl -fsS -X POST "${BASE_URL}/api/v1/blog" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{
    "title":"Smoke Test Zeta Article",
    "slug":"smoke-test-zeta-article",
    "summary":"Automated smoke test article",
    "contentMarkdown":"# Zeta Proof\n$$\\zeta(s) = \\sum_{n=1}^{\\infty} n^{-s}$$",
    "tags":["Mathematics","SmokeTest"],
    "isPublished":true
  }')

BLOG_ID=$(echo "${BLOG_RES}" | python3 -c "import sys,json; print(json.load(sys.stdin)['id'])")
BLOG_SLUG=$(echo "${BLOG_RES}" | python3 -c "import sys,json; print(json.load(sys.stdin)['slug'])")

# 11c. Unauthenticated guest reads the published blog index & article by slug
curl -fsS "${BASE_URL}/api/v1/public/blog" | grep -q "${BLOG_SLUG}"
curl -fsS "${BASE_URL}/api/v1/public/blog/${BLOG_SLUG}" | grep -q "Smoke Test Zeta Article"

# 11d. Instructor updates and deletes the test article
curl -fsS -X PUT "${BASE_URL}/api/v1/blog/${BLOG_ID}" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" \
  -H "Content-Type: application/json" \
  -d '{
    "title":"Smoke Test Zeta Article (Updated)",
    "slug":"smoke-test-zeta-article",
    "summary":"Updated summary",
    "contentMarkdown":"# Updated Body",
    "tags":["Mathematics"],
    "isPublished":true
  }' | grep -q "Updated"

curl -fsS -X DELETE "${BASE_URL}/api/v1/blog/${BLOG_ID}" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" > /dev/null

echo "  -> OK: Blog RBAC, public guest read, update & delete verified"

# 12. Verify Go Media Server WebSocket Signaling Upgrade & Final Cleanup
echo "[15/15] Verifying Go media-server WebSocket upgrade & cleaning up test course..."
WS_STATUS=$(curl -s --max-time 2 -o /dev/null -w "%{http_code}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "Connection: Upgrade" \
  -H "Upgrade: websocket" \
  -H "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==" \
  -H "Sec-WebSocket-Version: 13" \
  "${BASE_URL}/ws/live?session_id=smoke-room" || true)

if [[ "${WS_STATUS}" != "101" ]]; then
  echo "  -> FAIL: Expected 101 Switching Protocols from Go WebRTC SFU, got ${WS_STATUS}"
  exit 1
fi

curl -fsS -X DELETE "${BASE_URL}/api/v1/courses/${COURSE_ID}" \
  -b "${INST_COOKIES}" \
  -H "Authorization: Bearer ${INST_TOKEN}" \
  -H "X-XSRF-TOKEN: ${INST_XSRF}" > /dev/null
echo "  -> OK: WebSocket signaling upgraded (101) & test course cleaned up"


echo "=================================================="
echo " ALL 15 SMOKE TEST STAGES PASSED!"
echo "=================================================="

