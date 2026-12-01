package kz.korkem.invoice.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Login attempts not known to have succeeded (the login_attempt table). */
@Repository
@RequiredArgsConstructor
public class LoginAttemptRepository {

    private final NamedParameterJdbcTemplate jdbc;

    /** Makes the current transaction wait for others holding the same lock, until it ends. */
    public void lock(String name) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(:name, 0))", new MapSqlParameterSource("name", name), rs -> { });
    }

    public void insert(Instant at, String loginKey, String ip) {
        jdbc.update("insert into login_attempt (at, login_key, ip) values (:at, :key, :ip)", params(loginKey, ip)
                .addValue("at", Timestamp.from(at)));
    }

    /** When the {@code n}-th latest attempt since {@code since} happened, or null; a null key or ip matches any. */
    public Instant nthLatest(String loginKey, String ip, Instant since, int n) {
        List<Timestamp> at = jdbc.queryForList("select at from login_attempt where at > :since"
                + (loginKey == null ? "" : " and login_key = :key") + (ip == null ? "" : " and ip = :ip")
                + " order by at desc offset :skip limit 1", params(loginKey, ip)
                .addValue("since", Timestamp.from(since)).addValue("skip", n - 1), Timestamp.class);
        return at.isEmpty() ? null : at.getFirst().toInstant();
    }

    public void delete(String loginKey, String ip) {
        jdbc.update("delete from login_attempt where login_key = :key and ip = :ip", params(loginKey, ip));
    }

    public void deleteBefore(Instant time) {
        jdbc.update("delete from login_attempt where at < :time", new MapSqlParameterSource("time", Timestamp.from(time)));
    }

    /** Has this login been used successfully from this IP since {@code since}? */
    public boolean usedFrom(String username, String ip, Instant since) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from audit_log where action = 'LOGIN' and lower(username) = lower(:name)
                               and ip = :ip and at > :since)
                """, new MapSqlParameterSource("name", username).addValue("ip", ip)
                .addValue("since", Timestamp.from(since)), Boolean.class));
    }

    private static MapSqlParameterSource params(String loginKey, String ip) {
        return new MapSqlParameterSource("key", loginKey).addValue("ip", ip);
    }
}
