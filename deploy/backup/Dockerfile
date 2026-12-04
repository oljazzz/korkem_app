# The nightly backup job (deploy/cloud-run/backup-schedule.sh runs it on Cloud Run): pg_dump of the
# live database, restored into a throwaway Postgres inside this container to prove it works, then
# uploaded to a Cloud Storage bucket the web server has no access to.
FROM postgres:18-alpine
RUN apk add --no-cache curl ca-certificates
COPY run.sh /usr/local/bin/korkem-backup
USER postgres
WORKDIR /tmp
ENTRYPOINT ["/usr/local/bin/korkem-backup"]
