#!/bin/bash
# Keeps the audit log apart from the database, and emails when one user changes many records.
#   deploy/cloud-run/audit-export.sh <project-id> <alert-email>
#
# The server writes every audit entry to its log as an "AUDIT {json}" line, and a "MASS_CHANGE"
# warning when one user deletes or edits many records within a few minutes (app.audit.alert in
# application.yml). This script, safe to run again:
#   1. creates a Cloud Storage bucket the server cannot touch, whose files cannot be deleted or
#      replaced for RETENTION_DAYS, and routes the AUDIT lines there (a log sink);
#   2. creates an alerting policy that emails <alert-email> on every MASS_CHANGE line, on
#      LOGIN_ALERT (a login refused after too many wrong passwords: someone may be guessing), and on
#      BACKUP_FAILED from the nightly backup job (backup-schedule.sh).
# The entries hold client names and phones, like the database: the bucket is private to the project.
set -euo pipefail
[ $# -eq 2 ] || { echo "Қолдану: $0 <project-id> <alert-email>"; exit 1; }
PROJECT=$1 EMAIL=$2 REGION=europe-west1 SERVICE=korkem RETENTION_DAYS=${RETENTION_DAYS:-400}
BUCKET="$PROJECT-korkem-audit" SINK=korkem-audit POLICY_NAME="Korkem: қауіпсіздік" OLD_POLICY_NAME="Korkem: жаппай өзгеріс"
[[ $EMAIL == *@*.* ]] || { echo "Қате: email дұрыс емес."; exit 1; }
G=(gcloud --project "$PROJECT" --quiet)
"${G[@]}" beta --help >/dev/null 2>&1 || { echo "Тоқтатылды: gcloud beta керек: gcloud components install beta"; exit 1; }
POLICY=; trap '[ -z "$POLICY" ] || rm -f "$POLICY"' EXIT

"${G[@]}" services enable logging.googleapis.com monitoring.googleapis.com storage.googleapis.com

# 1. The bucket: private, in the service's region, every object kept RETENTION_DAYS
if ! "${G[@]}" storage buckets describe "gs://$BUCKET" >/dev/null 2>&1; then
  "${G[@]}" storage buckets create "gs://$BUCKET" --location="$REGION" --uniform-bucket-level-access \
    --public-access-prevention --retention-period="P${RETENTION_DAYS}D"
fi
FILTER="resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"$SERVICE\" AND textPayload:\"korkem.audit\""
if "${G[@]}" logging sinks describe "$SINK" >/dev/null 2>&1; then
  "${G[@]}" logging sinks update "$SINK" "storage.googleapis.com/$BUCKET" --log-filter="$FILTER"
else
  "${G[@]}" logging sinks create "$SINK" "storage.googleapis.com/$BUCKET" --log-filter="$FILTER"
fi
# The sink writes as its own account, which may only add files (not read, replace or delete them)
WRITER=$("${G[@]}" logging sinks describe "$SINK" --format='value(writerIdentity)')
"${G[@]}" storage buckets add-iam-policy-binding "gs://$BUCKET" --member="$WRITER" --role=roles/storage.objectCreator >/dev/null

# 2. The email channel (one per address) and the policy that uses it
CHANNEL=$("${G[@]}" beta monitoring channels list --filter="type=\"email\" AND labels.email_address=\"$EMAIL\"" \
  --format='value(name)' | head -1)
[ -n "$CHANNEL" ] || CHANNEL=$("${G[@]}" beta monitoring channels create --type=email \
  --display-name="Korkem: $EMAIL" --channel-labels="email_address=$EMAIL" --format='value(name)')
POLICY=$(mktemp)
cat >"$POLICY" <<EOF
{
  "displayName": "$POLICY_NAME",
  "combiner": "OR",
  "conditions": [{
    "displayName": "MASS_CHANGE, LOGIN_ALERT немесе BACKUP_FAILED журналда",
    "conditionMatchedLog": {
      "filter": "(resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"$SERVICE\" AND (textPayload:\"MASS_CHANGE\" OR textPayload:\"LOGIN_ALERT\")) OR (resource.type=\"cloud_run_job\" AND resource.labels.job_name=\"korkem-backup\" AND textPayload:\"BACKUP_FAILED\")"
    }
  }],
  "alertStrategy": { "notificationRateLimit": { "period": "300s" }, "autoClose": "1800s" },
  "notificationChannels": ["$CHANNEL"],
  "documentation": {
    "mimeType": "text/markdown",
    "content": "MASS_CHANGE: бір пайдаланушы аз уақытта көп жазбаны өшірді немесе өзгертті. LOGIN_ALERT: құпиясөз көп рет қате терілді, кіру бұғатталды (біреу құпиясөз іздеп жатуы мүмкін). BACKUP_FAILED: түнгі көшірме алынбады, себебі Cloud Run → Jobs → korkem-backup логында. Толығын Көркемдегі «Журнал» бетінен немесе Logs Explorer-дегі сол жолдан қараңыз."
  }
}
EOF
OLD=$("${G[@]}" monitoring policies list --format='value(name)' \
  --filter="displayName=\"$POLICY_NAME\" OR displayName=\"$OLD_POLICY_NAME\"" | head -1)
if [ -n "$OLD" ]; then "${G[@]}" monitoring policies update "$OLD" --policy-from-file="$POLICY" >/dev/null
else "${G[@]}" monitoring policies create --policy-from-file="$POLICY" >/dev/null; fi

echo "Дайын."
echo "  Журнал көшірмесі: gs://$BUCKET (файлдар $RETENTION_DAYS күн өшірілмейді; бірінші файл шамамен бір сағатта пайда болады)."
echo "  Алерт: «$POLICY_NAME» → $EMAIL."
echo "Мерзімді біржола бекіту (кейін қысқарту да, bucket-ті өшіру де мүмкін болмайды):"
echo "  gcloud --project $PROJECT storage buckets update gs://$BUCKET --lock-retention-period"
