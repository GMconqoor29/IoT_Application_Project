ALTER TABLE users ADD COLUMN last_totp_step bigint;
ALTER TABLE admin_sessions ADD COLUMN totp_verified boolean NOT NULL DEFAULT false;
UPDATE admin_sessions SET invalidated_at = now()
WHERE invalidated_at IS NULL AND user_id IN (SELECT id FROM users WHERE role='ADMIN');
