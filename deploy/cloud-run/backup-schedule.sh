#!/bin/bash
# Nightly backups without anyone's computer: a Cloud Run job dumps the live (Neon) database every night,
# proves the dump restores, and stores it in a Cloud Storage bucket the web server cannot reach.
#   deploy/cloud-run/backup-schedule.sh <project-id>
# Safe to run again (it updates what exists). Run deploy.sh first: this reads the database address
# from the running service. A failure is logged as BACKUP_FAILED, which audit-export.sh emails on.
# Files cannot be deleted for KEEP_DAYS and are removed after DELETE_DAYS.
set -euo pipefail
[ $# -eq 1 ] || { echo "Қолдану: $0 <project-id>"; exit 1; }
PROJECT=$1 REGION=europe-west1 SERVICE=korkem JOB=korkem-backup KEEP_DAYS=${KEEP_DAYS:-30} DELETE_DAYS=${DELETE_DAYS:-90}
BUCKET="$PROJECT-korkem-backups" IMAGE="$REGION-docker.pkg.dev/$PROJECT/cloud-run-source-deploy/$JOB"
cd "$(dirname "$0")/../.."
G=(gcloud --project "$PROJECT" --quiet)
LIFE=; trap '[ -z "$LIFE" ] || rm -f "$LIFE"' EXIT

"${G[@]}" services enable run.googleapis.com cloudbuild.googleapis.com cloudscheduler.googleapis.com storage.googleapis.com

# Where the database is, from the running service, so there is nothing to keep in sync
ENV=$("${G[@]}" run services describe $SERVICE --region $REGION --format=json) || { echo "Тоқтатылды: алдымен deploy.sh."; exit 1; }
get() { python3 -I -c 'import json,sys; print(next(e.get("value","") for e in json.load(sys.stdin)["spec"]["template"]["spec"]["containers"][0]["env"] if e["name"]==sys.argv[1]))' "$1" <<<"$ENV"; }
URL=$(get DB_URL) DBUSER=$(get DB_OWNER)
URL=${URL#jdbc:postgresql://}; HOST=${URL%%/*}; DB=${URL#*/}; DB=${DB%%\?*}

# The job's own account: reads the database password and adds files to the bucket, nothing else
SA="$JOB@$PROJECT.iam.gserviceaccount.com"
"${G[@]}" iam service-accounts describe "$SA" >/dev/null 2>&1 || { "${G[@]}" iam service-accounts create "$JOB"; sleep 10; }
"${G[@]}" secrets add-iam-policy-binding korkem-db-password --member="serviceAccount:$SA" --role=roles/secretmanager.secretAccessor >/dev/null

if ! "${G[@]}" storage buckets describe "gs://$BUCKET" >/dev/null 2>&1; then
  LIFE=$(mktemp)
  echo "{\"rule\":[{\"action\":{\"type\":\"Delete\"},\"condition\":{\"age\":$DELETE_DAYS}}]}" >"$LIFE"
  "${G[@]}" storage buckets create "gs://$BUCKET" --location="$REGION" --uniform-bucket-level-access \
    --public-access-prevention --retention-period="P${KEEP_DAYS}D" --lifecycle-file="$LIFE"
fi
"${G[@]}" storage buckets add-iam-policy-binding "gs://$BUCKET" --member="serviceAccount:$SA" --role=roles/storage.objectCreator >/dev/null

# The image is built by the same build account deploy.sh uses
"${G[@]}" builds submit deploy/backup --region "$REGION" --config deploy/backup/cloudbuild.yaml \
  --substitutions "_IMAGE=$IMAGE" \
  --service-account "projects/$PROJECT/serviceAccounts/$SERVICE-build@$PROJECT.iam.gserviceaccount.com"
"${G[@]}" run jobs deploy $JOB --image "$IMAGE" --region $REGION --service-account "$SA" \
  --cpu 1 --memory 1Gi --task-timeout 30m --max-retries 1 \
  --set-env-vars "PGHOST=$HOST,PGDATABASE=$DB,PGUSER=$DBUSER,BUCKET=$BUCKET" \
  --set-secrets "PGPASSWORD=korkem-db-password:latest"

# Every night at 03:00 Almaty time; the scheduler starts the job as the job's own account
"${G[@]}" run jobs add-iam-policy-binding $JOB --region $REGION --member="serviceAccount:$SA" --role=roles/run.invoker >/dev/null
RUN_URI="https://run.googleapis.com/v2/projects/$PROJECT/locations/$REGION/jobs/$JOB:run"
A=(--location "$REGION" --schedule "0 3 * * *" --time-zone Asia/Almaty --uri "$RUN_URI" --http-method POST
   --oauth-service-account-email "$SA")
if "${G[@]}" scheduler jobs describe "$JOB-nightly" --location "$REGION" >/dev/null 2>&1; then
  "${G[@]}" scheduler jobs update http "$JOB-nightly" "${A[@]}"
else
  "${G[@]}" scheduler jobs create http "$JOB-nightly" "${A[@]}"
fi

echo "Бірінші көшірме қазір алынып жатыр…"
if "${G[@]}" run jobs execute $JOB --region $REGION --wait >/dev/null; then
  echo "Дайын. Көшірмелер: gs://$BUCKET (әр түн 03:00, $KEEP_DAYS күн өшірілмейді, $DELETE_DAYS күннен кейін өшеді)."
  "${G[@]}" storage ls -l "gs://$BUCKET" | tail -3
else
  echo "Бірінші көшірме сәтсіз. Себебі: Cloud Run → Jobs → $JOB → Logs (BACKUP_FAILED жолы)."; exit 1
fi
