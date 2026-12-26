-- Removes everything the student portal added. Run only to take the feature out for good:
-- with PORTAL_ENABLED=false the tables are simply unused and can stay.
-- Take a database backup first.
BEGIN;
DROP TABLE IF EXISTS portal_camera_photos, portal_work_submissions, portal_work, portal_practice_submissions, portal_practice_progress, portal_bookmarks, portal_notices, portal_reviews, portal_accommodations,
    portal_jobs, portal_datasets,
    portal_score_changes, portal_exemptions, portal_integrity_events,
    portal_answers, portal_attempts, portal_tests, portal_series,
    portal_question_versions, portal_questions, portal_staff_scopes,
    portal_enrolments, portal_students;
DELETE FROM users WHERE role = 'STUDENT';
UPDATE users SET role = 'NONE' WHERE role IN ('INSTRUCTOR', 'REVIEWER');
COMMIT;
