package in.opennest.identity.internal.persistence;

import java.util.Optional;
import java.util.UUID;
import in.opennest.common.RequestFailure;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnProperty(name = "OPENNEST_GOOGLE_AUTH_ENABLED", havingValue = "true")
public class GoogleLinks {
    private static final String VERIFIED = """
            from users u
            join contact_verifications v on v.user_id=u.id and v.phone_number=u.phone_number
            join auth_identities t on t.user_id=u.id and t.issuer='https://telegram.org'
                and t.subject=cast(v.telegram_user_id as text)
            """;
    private static final String LINKED = VERIFIED + """
            join auth_identities g on g.user_id=u.id and g.google_link_id is not null
            where u.phone_verified_at is not null
            """;
    private final JdbcTemplate jdbc;

    public GoogleLinks(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Link(UUID userId, UUID linkId) {
        @Override public String toString() { return "Link[private]"; }
    }

    public Optional<Link> find(String subject) {
        return jdbc.query("select u.id, g.google_link_id " + LINKED + " and g.subject=?",
                (row, index) -> new Link(row.getObject(1, UUID.class), row.getObject(2, UUID.class)), subject)
                .stream().findFirst();
    }

    public boolean active(UUID userId, UUID linkId) {
        return !jdbc.queryForList("select 1 " + LINKED + " and u.id=? and g.google_link_id=?",
                Integer.class, userId, linkId).isEmpty();
    }

    public Optional<UUID> current(UUID userId) {
        return jdbc.queryForList("select g.google_link_id " + LINKED + " and u.id=?", UUID.class, userId).stream().findFirst();
    }

    private void lockVerified(UUID userId) {
        if (jdbc.queryForList("select 1 " + VERIFIED + " where u.id=? and u.phone_verified_at is not null for update of u",
                Integer.class, userId).isEmpty()) throw new RequestFailure(RequestFailure.Kind.FORBIDDEN);
    }

    @Transactional
    public UUID link(UUID userId, UUID previous, String subject) {
        lockVerified(userId);
        if (previous != null) remove(userId, previous);
        else if (current(userId).isPresent()) throw new RequestFailure(RequestFailure.Kind.CONFLICT);
        UUID linkId = UUID.randomUUID();
        int updated = jdbc.update("""
                insert into auth_identities(id, user_id, issuer, subject, google_link_id)
                values (?, ?, 'https://accounts.google.com', ?, ?)
                on conflict (issuer, subject) do update set google_link_id=excluded.google_link_id
                where auth_identities.user_id=excluded.user_id and auth_identities.google_link_id is null
                """, UUID.randomUUID(), userId, subject, linkId);
        if (updated != 1) throw new RequestFailure(RequestFailure.Kind.CONFLICT);
        return linkId;
    }

    @Transactional
    public void unlink(UUID userId, UUID previous) {
        lockVerified(userId);
        remove(userId, previous);
    }

    private void remove(UUID userId, UUID previous) {
        if (jdbc.update("delete from auth_identities where user_id=? and google_link_id=?", userId, previous) != 1)
            throw new RequestFailure(RequestFailure.Kind.CONFLICT);
    }
}
