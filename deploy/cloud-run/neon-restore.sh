#!/bin/bash
# Restores a backup (pg_dump -Fc) into an EMPTY Neon database. Asks for the password, never stores it.
#   deploy/cloud-run/neon-restore.sh <host> <user> <database> <file.dump>
set -euo pipefail
[ $# -eq 4 ] || { echo "Қолдану: $0 <host> <user> <database> <file.dump>"; exit 1; }
HOST=${1/-pooler./.}; FILE=$4   # restoring needs the direct endpoint, not the pooler
[ -f "$FILE" ] || { echo "Қате: $FILE табылмады"; exit 1; }
read -rsp "Neon құпиясөзі (көрінбейді): " PGPASSWORD; echo
export PGPASSWORD PGHOST=$HOST PGUSER=$2 PGDATABASE=$3 PGPORT=${PGPORT:-5432}
export PGSSLMODE=${PGSSLMODE:-verify-full} PGSSLROOTCERT=/ca.pem
pg() { docker run --rm -i -e PGPASSWORD -e PGHOST -e PGUSER -e PGDATABASE -e PGPORT -e PGSSLMODE -e PGSSLROOTCERT \
  -v /etc/ssl/cert.pem:/ca.pem:ro postgres:18-alpine "$@"; }
TABLES=$(pg psql -Atc "select count(*) from pg_tables where schemaname = 'public'" < /dev/null)
[ "$TABLES" = 0 ] || { echo "Тоқтатылды: базада $TABLES кесте бар. Тек бос базаға құйылады."; exit 1; }
pg pg_restore --no-owner --no-privileges --exit-on-error --single-transaction -d "$PGDATABASE" < "$FILE"
pg psql -At -F ': ' -c "select 'жүкқұжат', count(*) from invoice union all select 'клиент', count(*) from client union all select 'төлем', count(*) from payment" < /dev/null
echo "Дайын."
