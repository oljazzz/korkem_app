-- Login throttling. Kept apart from audit_log: an attempt is recorded before the password is checked (so
-- parallel guesses cannot slip under the limit) and removed on success. login_key is a keyed hash of what
-- was typed, known login or not: people sometimes type their password there, and unknown logins must be
-- throttled exactly like known ones or the difference would reveal which exist.
create table login_attempt (
    id        bigserial primary key,
    at        timestamp with time zone not null,
    login_key varchar(64) not null,
    ip        varchar(45) not null
);
create index login_attempt_login_idx on login_attempt (login_key, at desc);
create index login_attempt_ip_idx on login_attempt (ip, at desc);

-- Sessions ended by signing out: their tokens stay refused until they would have expired anyway.
create table revoked_session (
    sid           uuid primary key,
    expires_at    timestamp with time zone not null
);

drop index audit_log_failed_login_user_idx;
drop index audit_log_failed_login_ip_idx;
