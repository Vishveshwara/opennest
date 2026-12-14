package in.opennest.identity.internal.persistence;

import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AdminAccounts {
    private final JdbcTemplate jdbc;
    private final Set<UUID> accountIds;

    public AdminAccounts(JdbcTemplate jdbc, Environment environment) {
        this.jdbc = jdbc;
        String configured = environment.getProperty("OPENNEST_ADMIN_ACCOUNT_IDS", "").strip();
        try {
            accountIds = configured.isEmpty() ? Set.of() : Arrays.stream(configured.split(",", -1))
                    .map(String::strip).map(AdminAccounts::parseId).collect(Collectors.toUnmodifiableSet());
        } catch (IllegalArgumentException failure) {
            throw new IllegalStateException("OPENNEST_ADMIN_ACCOUNT_IDS must contain comma-separated OpenNest account UUIDs");
        }
    }

    private static UUID parseId(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
        return id;
    }

    public boolean includes(UUID accountId) {
        return accountIds.contains(accountId) && Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                    select 1 from users u
                    join contact_verifications v on v.user_id = u.id and v.phone_number = u.phone_number
                    join auth_identities a on a.user_id = u.id and a.issuer = 'https://telegram.org'
                        and a.subject = cast(v.telegram_user_id as text)
                    where u.id = ? and u.phone_verified_at is not null
                )
                """, Boolean.class, accountId));
    }
}
