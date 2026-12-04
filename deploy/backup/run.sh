#!/bin/sh
# Runs inside the backup job. Needs PGHOST, PGDATABASE, PGUSER, PGPASSWORD and BUCKET; with
# DRY_RUN=1 it stops before the upload (for a local check). Every failure line starts with
# BACKUP_FAILED, which the alerting policy emails on.
set -eu
umask 077
fail() { echo "BACKUP_FAILED: $1" >&2; exit 1; }
for v in PGHOST PGDATABASE PGUSER PGPASSWORD; do eval "[ -n \"\${$v:-}\" ]" || fail "$v is not set"; done
export PGSSLMODE=${PGSSLMODE:-verify-full} PGCONNECT_TIMEOUT=60
# Neon's certificate is checked against the system CAs; PGSSLMODE=disable is for a local check only
[ "$PGSSLMODE" != verify-full ] || export PGSSLROOTCERT=system
NAME="neon-$(date -u +%Y-%m-%d-%H%M%S).dump"
pg_dump -Fc --no-owner --no-privileges -f /tmp/live.dump || fail "pg_dump"
unset PGPASSWORD

# A throwaway server, reachable only through its socket in /tmp
unset PGHOST PGUSER PGDATABASE PGSSLMODE PGSSLROOTCERT
initdb -D /tmp/pg -U postgres -A trust -E UTF8 --no-locale >/dev/null || fail "initdb"
pg_ctl -D /tmp/pg -o "-c listen_addresses='' -k /tmp" -w start >/dev/null || fail "pg_ctl start"
export PGHOST=/tmp PGUSER=postgres
createdb check || fail "createdb"
# Neon's dump sets a column option (pg_attver) that ordinary Postgres does not know; only those exact
# statements are dropped, never table data, and anything else unknown still stops the restore
CLEAN='/^COPY .* FROM stdin;$/ {data=1} data {print; if ($0 == "\\.") data=0; next}
  /^ALTER TABLE ONLY public\.[a-z_]+ ALTER COLUMN [a-z_]+ SET \(pg_attver=[0-9]+\);$/ {next} {print}'
pg_restore --no-owner --no-privileges -f - /tmp/live.dump | LC_ALL=C awk "$CLEAN" \
  | psql -qX -d check -v ON_ERROR_STOP=1 --single-transaction >/dev/null || fail "restore"
q() { psql -X -d check -v ON_ERROR_STOP=1 -At -c "$1"; }
[ "$(q 'select count(*) from invoice')" -gt 0 ] || fail "no invoices in the restored copy"
[ "$(q 'select bool_and(success) from flyway_schema_history')" = t ] || fail "migrations incomplete"
[ "$(q "select count(*) from pg_trigger where tgrelid = 'audit_log'::regclass and not tgisinternal")" = 2 ] || fail "audit_log triggers missing"
COUNTS=$(q "select 'invoices=' || (select count(*) from invoice) || ' clients=' || (select count(*) from client) || ' payments=' || (select count(*) from payment) || ' audit=' || (select count(*) from audit_log)")
# What is kept is dumped from the clean copy, so any Postgres can restore it
pg_dump -d check -Fc --no-owner --no-privileges -f /tmp/clean.dump || fail "clean dump"
pg_ctl -D /tmp/pg -m fast stop >/dev/null
SIZE=$(wc -c < /tmp/clean.dump | tr -d ' ')

if [ "${DRY_RUN:-}" = 1 ]; then echo "BACKUP_OK (dry run) $NAME bytes=$SIZE $COUNTS"; exit 0; fi
[ -n "${BUCKET:-}" ] || fail "BUCKET is not set"
# The job's own service account, through the metadata server: no key file anywhere
TOKEN=$(curl -sf -H 'Metadata-Flavor: Google' \
  'http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token' \
  | sed -E 's/.*"access_token":"([^"]+)".*/\1/') || fail "no access token"
curl -sf -o /dev/null -X POST -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/octet-stream' \
  --data-binary @/tmp/clean.dump "https://storage.googleapis.com/upload/storage/v1/b/$BUCKET/o?uploadType=media&name=$NAME" \
  || fail "upload to gs://$BUCKET"
echo "BACKUP_OK gs://$BUCKET/$NAME bytes=$SIZE $COUNTS"
