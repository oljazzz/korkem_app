package kz.korkem.invoice.service;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import kz.korkem.invoice.dto.AuditDtos.AuditEntryDto;
import kz.korkem.invoice.dto.AuditDtos.AuditFilter;
import kz.korkem.invoice.dto.AuditDtos.Change;
import kz.korkem.invoice.dto.PageResponse;
import kz.korkem.invoice.enums.AuditAction;
import kz.korkem.invoice.enums.AuditEntityType;
import kz.korkem.invoice.properties.AuditAlertProperties;
import kz.korkem.invoice.repository.AuditLogRepository;
import kz.korkem.invoice.security.CurrentUser;
import kz.korkem.invoice.util.Snapshot;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The audit log: who created, changed or deleted what, with the values before and after.
 * Services call it inside their own transaction, after the change is applied, so failed changes
 * leave no entry. Deleted records keep their full last state here.
 *
 * <p>Each committed entry is also written to the server log as one {@code AUDIT {json}} line: on Cloud
 * Run that log is kept apart from the database (deploy/cloud-run/audit-export.sh). When one user
 * deletes or edits many records within a few minutes, a {@code MASS_CHANGE} warning follows.
 */
@Service
@RequiredArgsConstructor
public class AuditService {

    private static final TypeReference<Map<String, Change>> CHANGES = new TypeReference<>() {};

    private final AuditLogRepository log;
    private final CurrentUser currentUser;
    private final Clock clock;
    private final JsonMapper json;
    private final ObjectProvider<Tracer> tracer;
    private final AuditAlertProperties alert;

    private static final Logger MIRROR = LoggerFactory.getLogger("korkem.audit");
    private static final Logger ALERT = LoggerFactory.getLogger("korkem.audit.alert");
    private static final Set<AuditAction> CHANGES_OF_RECORDS = EnumSet.of(AuditAction.UPDATE, AuditAction.DELETE, AuditAction.MERGE);

    @Transactional(propagation = Propagation.MANDATORY)
    public void created(AuditEntityType type, Long id, String label, Snapshot state) {
        write(AuditAction.CREATE, type, id, label, diff(Map.of(), state.fields()));
    }

    /** Nothing is logged when no field changed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void updated(AuditEntityType type, Long id, String label, Snapshot before, Snapshot after) {
        Map<String, Map<String, Object>> changes = diff(before.fields(), after.fields());
        if (!changes.isEmpty()) write(AuditAction.UPDATE, type, id, label, changes);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleted(AuditEntityType type, Long id, String label, Snapshot state) {
        write(AuditAction.DELETE, type, id, label, diff(state.fields(), Map.of()));
    }

    /** A merge into record {@code id}: its own changes plus {@code extra} facts (what was merged in). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void merged(AuditEntityType type, Long id, String label, Snapshot before, Snapshot after, Snapshot extra) {
        Map<String, Map<String, Object>> changes = diff(before.fields(), after.fields());
        changes.putAll(facts(extra));
        write(AuditAction.MERGE, type, id, label, changes);
    }

    /** Facts with no "before" side, stored as new values. */
    private static Map<String, Map<String, Object>> facts(Snapshot s) {
        Map<String, Map<String, Object>> changes = new LinkedHashMap<>();
        s.fields().forEach((k, v) -> changes.put(k, Map.of("new", v)));
        return changes;
    }

    /**
     * A sign-in event of {@code username} (the request is not authenticated yet, or not as them).
     * Runs in a transaction of its own: a failed login is recorded although the login itself fails.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void session(AuditAction action, String username, Long userId, Snapshot details) {
        insert(username, action, AuditEntityType.USER, userId, username, facts(details));
    }

    /** Something done to a record that is not a change of its fields (e.g. its sessions were ended). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void event(AuditAction action, AuditEntityType type, Long id, String label, Snapshot details) {
        write(action, type, id, label, facts(details));
    }

    /** The current user downloaded a list or report; {@code details} say which part of it. */
    @Transactional
    public void exported(AuditEntityType type, Long id, String file, Snapshot details) {
        write(AuditAction.EXPORT, type, id, file, facts(details));
    }

    @Transactional(readOnly = true)
    public PageResponse<AuditEntryDto> search(AuditFilter filter, int page, int size) {
        int pageSize = PageResponse.clampSize(size);
        page = PageResponse.clampPage(page);
        var items = log.find(filter, page, pageSize).stream()
                .map(r -> new AuditEntryDto(r.id(), r.at(), r.username(), r.action(), r.entityType(), r.entityId(),
                        r.entityLabel(), json.readValue(r.changes(), CHANGES), r.traceId(), r.ip()))
                .toList();
        return new PageResponse<>(items, log.count(filter), page, pageSize);
    }

    /** Fields whose value differs, as {"field": {"old": …, "new": …}}; a missing side is left out. */
    static Map<String, Map<String, Object>> diff(Map<String, Object> before, Map<String, Object> after) {
        Set<String> fields = new LinkedHashSet<>(before.keySet());
        fields.addAll(after.keySet());
        Map<String, Map<String, Object>> changes = new LinkedHashMap<>();
        for (String f : fields) {
            Object old = before.get(f);
            Object now = after.get(f);
            if (Objects.equals(old, now)) continue;
            Map<String, Object> change = new LinkedHashMap<>();
            if (old != null) change.put("old", old);
            if (now != null) change.put("new", now);
            changes.put(f, change);
        }
        return changes;
    }

    private void write(AuditAction action, AuditEntityType type, Long id, String label,
                       Map<String, Map<String, Object>> changes) {
        insert(currentUser.username(), action, type, id, label, changes);
    }

    private void insert(String username, AuditAction action, AuditEntityType type, Long id, String label,
                        Map<String, Map<String, Object>> changes) {
        Instant at = clock.instant();
        String traceId = traceId();
        String ip = currentUser.ip();
        log.insert(at, username, action, type, id, label, json.writeValueAsString(changes), traceId, ip);

        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("at", at.toString());
        entry.put("user", username);
        entry.put("action", action);
        entry.put("type", type);
        entry.put("id", id);
        entry.put("label", label);
        entry.put("changes", changes);
        entry.put("traceId", traceId);
        entry.put("ip", ip);
        String line = json.writeValueAsString(entry);
        String warning = massChange(username, action, at);
        afterCommit(() -> {
            MIRROR.info("AUDIT {}", line);
            if (warning != null) ALERT.warn(warning);
        });
    }

    /** The warning to log when this entry makes the user's recent deletes or changes reach a threshold. */
    private String massChange(String username, AuditAction action, Instant at) {
        if (username == null || !CHANGES_OF_RECORDS.contains(action) || alert.windowMinutes() <= 0) return null;
        Instant since = at.minus(Duration.ofMinutes(alert.windowMinutes()));
        if (action == AuditAction.DELETE && alert.deletes() > 0) {
            long n = log.countRecent(username, EnumSet.of(AuditAction.DELETE), since);
            // Once at the threshold, then again at each multiple, so a long run keeps reminding
            if (n % alert.deletes() == 0) return warning(username, n, "deleted", at);
        }
        if (alert.changes() > 0) {
            long n = log.countRecent(username, CHANGES_OF_RECORDS, since);
            if (n % alert.changes() == 0) return warning(username, n, "changed", at);
        }
        return null;
    }

    private String warning(String username, long n, String what, Instant at) {
        return "MASS_CHANGE user=%s %s=%d within=%dmin at=%s".formatted(username, what, n, alert.windowMinutes(), at);
    }

    /** Runs {@code task} once the current transaction commits (at once when there is none). */
    private static void afterCommit(Runnable task) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            task.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                task.run();
            }
        });
    }

    private String traceId() {
        Tracer t = tracer.getIfAvailable();
        Span span = t == null ? null : t.currentSpan();
        return span == null ? null : span.context().traceId();
    }
}
