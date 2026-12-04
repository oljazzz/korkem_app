package kz.korkem.invoice.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * When one user changes many records in a short time (application.yml → app.audit.alert), the server
 * writes a MASS_CHANGE warning to its log, which a Cloud Monitoring policy turns into an email.
 * {@code deletes}: deleted records within {@code windowMinutes}; {@code changes}: deleted, edited or
 * merged ones. 0 turns that check off.
 */
@ConfigurationProperties("app.audit.alert")
public record AuditAlertProperties(int windowMinutes, int deletes, int changes) {}
