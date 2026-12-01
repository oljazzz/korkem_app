package kz.korkem.invoice.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Sessions the user signed out of (the revoked_session table). */
@Repository
@RequiredArgsConstructor
public class RevokedSessionRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public void revoke(UUID sid, Instant expiresAt) {
        jdbc.update("insert into revoked_session (sid, expires_at) values (:sid, :until) on conflict do nothing",
                new MapSqlParameterSource("sid", sid).addValue("until", Timestamp.from(expiresAt)));
    }

    public boolean isRevoked(UUID sid) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from revoked_session where sid = :sid)",
                new MapSqlParameterSource("sid", sid), Boolean.class));
    }

    public void deleteExpired(Instant now) {
        jdbc.update("delete from revoked_session where expires_at < :now", new MapSqlParameterSource("now", Timestamp.from(now)));
    }
}
