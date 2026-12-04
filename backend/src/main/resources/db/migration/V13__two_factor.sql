-- Two-step login with an authenticator app (TOTP, RFC 6238).
-- totp_secret: the app's shared key, encrypted with TOTP_KEY (AES-GCM), so a copy of the database
--   alone cannot produce codes. Set on setup, used for logins only once totp_enabled is true.
-- totp_last_step: the 30-second step of the last accepted code; a code is never accepted twice.
-- totp_recovery: SHA-256 hashes of the unused one-time recovery codes, one per line.
alter table app_user
    add column totp_secret    varchar(200),
    add column totp_enabled   boolean not null default false,
    add column totp_last_step bigint,
    add column totp_recovery  text;
