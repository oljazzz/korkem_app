#!/bin/bash
# Backs up the live (Neon) database into old-db/ (gitignored) and proves the file restores.
# Reads only. The password comes from Secret Manager into memory; it is never shown or written.
#   deploy/cloud-run/backup.sh <project-id>
set -euo pipefail
umask 077
[ $# -eq 1 ] || { echo "Қолдану: $0 <project-id>"; exit 1; }
cd "$(dirname "$0")/../.."
git check-ignore -q old-db/x.dump || { echo "Тоқтатылды: old-db gitignore-да жоқ."; exit 1; }
docker info >/dev/null 2>&1 || { echo "Тоқтатылды: Docker өшірулі."; exit 1; }
mkdir -p old-db
IMG=postgres:18-alpine NAME=korkem-backup-check-$$ OUT="old-db/neon-$(date +%Y-%m-%d-%H%M%S).dump"
trap 'rm -f "$OUT.part"; docker rm -f "$NAME" >/dev/null 2>&1 || true' EXIT
fail() { echo "Қате: $1 Көшірме сақталған жоқ."; exit 1; }
G=(gcloud --project "$1" --quiet)

# The server's own role may not read everything, so this connects as the owner of the tables.
# Where the database is: from the running service, so there is nothing to keep in sync
ENV=$("${G[@]}" run services describe korkem --region europe-west1 --format=json) || fail "Cloud Run сервисі оқылмады."
get() { python3 -I -c 'import json,sys; print(next(e.get("value","") for e in json.load(sys.stdin)["spec"]["template"]["spec"]["containers"][0]["env"] if e["name"]==sys.argv[1]))' "$1" <<<"$ENV"; }
URL=$(get DB_URL) PGUSER=$(get DB_OWNER 2>/dev/null || get DB_USER)
URL=${URL#jdbc:postgresql://}; PGHOST=${URL%%/*}; PGDATABASE=${URL#*/}; PGDATABASE=${PGDATABASE%%\?*}
PGPASSWORD=$("${G[@]}" secrets versions access latest --secret korkem-db-password) || fail "Құпиясөз Secret Manager-ден оқылмады."
export PGHOST PGUSER PGDATABASE PGPASSWORD PGPORT=${PGPORT:-5432} PGSSLMODE=${PGSSLMODE:-verify-full} PGSSLROOTCERT=/ca.pem PGCONNECT_TIMEOUT=60

echo "Көшірме алынып жатыр…"
docker run --rm -e PGHOST -e PGUSER -e PGDATABASE -e PGPASSWORD -e PGPORT -e PGSSLMODE -e PGSSLROOTCERT -e PGCONNECT_TIMEOUT \
  -v /etc/ssl/cert.pem:/ca.pem:ro $IMG pg_dump -Fc --no-owner --no-privileges > "$OUT.part" || fail "Neon-нан оқу сәтсіз."
unset PGPASSWORD

echo "Қалпына келтіріп тексерілуде…"
docker run -d --name "$NAME" --network none -e POSTGRES_PASSWORD=local $IMG >/dev/null
# Over TCP: the image's first-start server listens on the socket only, so this waits for the real one
for _ in $(seq 1 60); do docker exec "$NAME" pg_isready -qh 127.0.0.1 -U postgres && break; sleep 1; done
docker exec "$NAME" createdb -U postgres check || fail "Тексеру базасы ашылмады."
# Neon's dump sets a column option (pg_attver) that ordinary Postgres does not know. Only those exact
# statements are dropped, and never inside table data; anything else unknown still stops the restore.
CLEAN='/^COPY .* FROM stdin;$/ {data=1} data {print; if ($0 == "\\.") data=0; next}
  /^ALTER TABLE ONLY public\.[a-z_]+ ALTER COLUMN [a-z_]+ SET \(pg_attver=[0-9]+\);$/ {next} {print}'
docker exec -i "$NAME" pg_restore --no-owner --no-privileges -f - < "$OUT.part" | LC_ALL=C awk "$CLEAN" \
  | docker exec -i "$NAME" psql -qX -U postgres -d check -v ON_ERROR_STOP=1 --single-transaction >/dev/null || fail "Файл қалпына келмеді."
q() { docker exec "$NAME" psql -U postgres -d check -v ON_ERROR_STOP=1 -At -F ': ' -c "$1"; }
N=$(q "select count(*) from invoice") || fail "Кестелер жоқ."
[ "$N" -gt 0 ] || fail "Базада жүкқұжат жоқ."
[ "$(q 'select bool_and(success) from flyway_schema_history')" = t ] || fail "Миграциялар толық емес."
[ "$(q "select count(*) from pg_trigger where tgrelid = 'audit_log'::regclass and not tgisinternal")" = 2 ] || fail "Журналдың қорғаныс триггерлері жоқ."
q "select 'жүкқұжат', count(*)::text from invoice union all select 'соңғы №', max(number)::text from invoice union all select 'клиент', count(*)::text from client
   union all select 'төлем', count(*)::text from payment union all select 'журнал', count(*)::text from audit_log"
# The saved file is dumped again from the clean copy, so any Postgres can restore it; then it is
# restored once more and every table compared row by row
docker exec "$NAME" pg_dump -U postgres -d check -Fc --no-owner --no-privileges > "$OUT.part" || fail "Таза файл жасалмады."
docker exec "$NAME" createdb -U postgres check2 || fail "Тексеру базасы ашылмады."
docker exec -i "$NAME" pg_restore -U postgres -d check2 --no-owner --no-privileges --exit-on-error < "$OUT.part" || fail "Таза файл қалпына келмеді."
sums() { docker exec -i "$NAME" psql -qX -U postgres -d "$1" -v ON_ERROR_STOP=1 -At <<'SQL'
select format('select %L, count(*), md5(string_agg(t::text, chr(10) order by t::text)) from public.%I t', tablename, tablename)
from pg_tables where schemaname = 'public' order by tablename \gexec
SQL
}
A=$(sums check) || fail "Салыстыру сәтсіз."
B=$(sums check2) || fail "Салыстыру сәтсіз."
[ "$(wc -l <<<"$A")" -ge 10 ] && [ "$A" = "$B" ] || fail "Файлдағы деректер сәйкес келмеді."
mv "$OUT.part" "$OUT"
echo "Дайын: $OUT ($(du -h "$OUT" | cut -f1 | tr -d ' '))"
