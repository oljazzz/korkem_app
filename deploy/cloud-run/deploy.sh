#!/bin/bash
# Builds the repository's Dockerfile in Google Cloud and deploys it to Cloud Run. First run asks for
# the secrets (kept in Secret Manager, never on disk); later runs reuse them.
#   deploy/cloud-run/deploy.sh <project-id> <neon-host> <neon-user> <neon-database>
set -euo pipefail
[ $# -eq 4 ] || { echo "Қолдану: $0 <project-id> <neon-host> <neon-user> <neon-database>"; exit 1; }
PROJECT=$1 HOST=${2/-pooler./.} DBUSER=$3 DB=$4 REGION=europe-west1 SERVICE=korkem
cd "$(dirname "$0")/../.."
# Nothing typed or pasted is shown, even before a prompt appears
TTY=; POLICY=; [ ! -t 0 ] || { TTY=$(stty -g); stty -echo; }
trap '[ -z "$TTY" ] || stty "$TTY"; [ -z "$POLICY" ] || rm -f "$POLICY"' EXIT
# Personal data must never leave with the source: check what would be uploaded, every time
LIST=$(gcloud meta list-files-for-upload .)
if grep -qE '^(old-db|migration)/|(^|/)old-db/|\.dump$|(^|/)\.env' <<<"$LIST"; then
  echo "Тоқтатылды: жүктелетін файлдардың ішінде жеке деректер бар."; exit 1
fi
# And nothing the build needs may be missing: every tracked migration has to be in the upload
while read -r f; do
  grep -qxF "$f" <<<"$LIST" || { echo "Тоқтатылды: $f жүктелмейді."; exit 1; }
done < <(git ls-files 'backend/src/main/**/db/migration/*')
G=(gcloud --project "$PROJECT" --quiet)
# Ask for everything first, and check the database password before anything is created
has() { "${G[@]}" secrets describe "$1" >/dev/null 2>&1; }
echo "Тексеріліп жатыр, күтіңіз. Құпиясөзді тек сұрағанда енгізіңіз."
db_ok() { PGPASSWORD=$1 docker run --rm -e PGPASSWORD -v /etc/ssl/cert.pem:/ca.pem:ro postgres:18-alpine psql -w \
  "host=$HOST user=$DBUSER dbname=$DB sslmode=verify-full sslrootcert=/ca.pem connect_timeout=30" \
  -Atc 'select count(*) from invoice' >/dev/null 2>&1; }
docker info >/dev/null 2>&1 || { echo "Тоқтатылды: Docker өшірулі."; exit 1; }
NEONPW= ADMINPW=
# A stored password that no longer opens the database (it was rotated) is asked for again
if ! has korkem-db-password || ! db_ok "$("${G[@]}" secrets versions access latest --secret korkem-db-password 2>/dev/null)"; then
  read -rsp "Neon құпиясөзі (көрінбейді): " NEONPW; echo
  db_ok "$NEONPW" || { echo "Тоқтатылды: Neon-ға кіру болмады (құпиясөз қате). Ештеңе өзгертілген жоқ."; exit 1; }
fi
echo "Neon құпиясөзі дұрыс."
if ! has korkem-admin-password; then
  read -rsp "ADMIN_PASSWORD, кемінде 10 таңба (көрінбейді): " ADMINPW; echo
  [ ${#ADMINPW} -ge 10 ] || { echo "Қате: кемінде 10 таңба керек"; exit 1; }
fi
"${G[@]}" services enable run.googleapis.com cloudbuild.googleapis.com artifactregistry.googleapis.com secretmanager.googleapis.com
SA="$SERVICE-run@$PROJECT.iam.gserviceaccount.com"
"${G[@]}" iam service-accounts describe "$SA" >/dev/null 2>&1 || { "${G[@]}" iam service-accounts create "$SERVICE-run"; sleep 10; }
# Builds run as their own account, which can build and push images and nothing else
BSA="$SERVICE-build@$PROJECT.iam.gserviceaccount.com"
"${G[@]}" iam service-accounts describe "$BSA" >/dev/null 2>&1 || { "${G[@]}" iam service-accounts create "$SERVICE-build"; sleep 10; }
"${G[@]}" projects add-iam-policy-binding "$PROJECT" --member="serviceAccount:$BSA" --role=roles/run.builder --condition=None >/dev/null
secret() { # name, value (used only if the secret does not exist yet)
  if has "$1"; then
    # A new value replaces the old version, which is then destroyed
    if [ "$1" = korkem-db-password ] && [ -n "$2" ]; then
      local old; old=$("${G[@]}" secrets versions list "$1" --filter=state=enabled --format='value(name.basename())')
      printf %s "$2" | "${G[@]}" secrets versions add "$1" --data-file=- >/dev/null
      for v in $old; do "${G[@]}" secrets versions destroy "$v" --secret "$1" >/dev/null; done
    fi
  else printf %s "$2" | "${G[@]}" secrets create "$1" --replication-policy=automatic --data-file=-; fi
  [ "$1" = korkem-db-password ] || "${G[@]}" secrets add-iam-policy-binding "$1" --member="serviceAccount:$SA" --role=roles/secretmanager.secretAccessor >/dev/null
}
secret korkem-app-db-password "$(openssl rand -hex 32)"
secret korkem-db-password "$NEONPW"
secret korkem-jwt-secret "$(openssl rand -base64 48 | tr -d '\n')"
# Encrypts the two-step login keys; kept apart from the database, never changed (that turns 2FA off)
secret korkem-totp-key "$(openssl rand -base64 48 | tr -d '\n')"
secret korkem-admin-password "$ADMINPW"
# Migrations run here, as the owner of the tables; the server gets a role that can use the data but not
# change the schema, the audit log's protection or its entries. It never sees the owner's password.
JDBC="jdbc:postgresql://$HOST/$DB?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory"
APPUSER=korkem_app
OWNERPW=$("${G[@]}" secrets versions access latest --secret korkem-db-password)
APPPW=$("${G[@]}" secrets versions access latest --secret korkem-app-db-password)
echo "Миграциялар үшін образ жиналып жатыр…"
docker build -q -t korkem-migrate . >/dev/null
DB_URL=$JDBC DB_USER=$DBUSER DB_PASSWORD=$OWNERPW docker run --rm -e DB_URL -e DB_USER -e DB_PASSWORD \
  --entrypoint java korkem-migrate -jar app.jar migrate 2>/dev/null || { echo "Тоқтатылды: миграция сәтсіз. Сайт бұрынғы нұсқада қалды."; exit 1; }
PGPASSWORD=$OWNERPW APPPW=$APPPW docker run --rm -i -e PGPASSWORD -e APPPW -v /etc/ssl/cert.pem:/ca.pem:ro postgres:18-alpine psql -qwX \
  "host=$HOST user=$DBUSER dbname=$DB sslmode=verify-full sslrootcert=/ca.pem connect_timeout=30" -v app="$APPUSER" \
  < deploy/cloud-run/db-role.sql || { echo "Тоқтатылды: дерекқор рөлі орнатылмады. Сайт бұрынғы нұсқада қалды."; exit 1; }
# One small instance that sleeps when idle: the cost limits. Four connections are plenty for one shop.
"${G[@]}" run deploy $SERVICE --source . --region $REGION --service-account "$SA" --build-service-account "projects/$PROJECT/serviceAccounts/$BSA" --allow-unauthenticated \
  --cpu 1 --memory 512Mi --min-instances 0 --max-instances 1 --concurrency 40 --timeout 120 --cpu-throttling --cpu-boost \
  --set-env-vars "^##^APP_ENV=prod##COOKIE_SECURE=true##DB_USER=$APPUSER##DB_OWNER=$DBUSER##DB_URL=$JDBC##SPRING_FLYWAY_ENABLED=false##SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE=4##SPRING_DATASOURCE_HIKARI_MINIMUMIDLE=0##SPRING_DATASOURCE_HIKARI_IDLETIMEOUT=60000##SERVER_TOMCAT_THREADS_MAX=15##TRACING_SAMPLING=0##API_DOCS_ENABLED=false" \
  --set-secrets "DB_PASSWORD=korkem-app-db-password:latest,JWT_SECRET=korkem-jwt-secret:latest,ADMIN_PASSWORD=korkem-admin-password:latest,TOTP_KEY=korkem-totp-key:latest"
# The server used to read the owner's password; now that the new version runs without it, it may not
"${G[@]}" secrets remove-iam-policy-binding korkem-db-password --member="serviceAccount:$SA" --role=roles/secretmanager.secretAccessor >/dev/null 2>&1 || true
# Old images would outgrow the free 0.5 GB of storage: keep only the latest two
POLICY=$(mktemp)
echo '[{"name":"keep","action":{"type":"Keep"},"mostRecentVersions":{"keepCount":2}},{"name":"old","action":{"type":"Delete"},"condition":{"olderThan":"1d"}}]' > "$POLICY"
"${G[@]}" artifacts repositories set-cleanup-policies cloud-run-source-deploy --location $REGION --policy "$POLICY" --no-dry-run >/dev/null || echo "Ескерту: ескі образдарды тазалау қосылмады (деплойға әсер етпейді)."
URL=$("${G[@]}" run services describe $SERVICE --region $REGION --format 'value(status.url)')
curl -sS --max-time 60 "$URL/api/health"; echo; echo "Дайын: $URL"
