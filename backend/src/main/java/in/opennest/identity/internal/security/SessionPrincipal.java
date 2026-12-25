package in.opennest.identity.internal.security;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

public record SessionPrincipal(UUID userId, String realm, Instant authenticatedAt, UUID googleLinkId) implements Serializable {
    public SessionPrincipal(UUID userId, String realm, Instant authenticatedAt) {
        this(userId, realm, authenticatedAt, null);
    }

    public boolean recent(Instant now) {
        return !now.isBefore(authenticatedAt) && now.isBefore(authenticatedAt.plusSeconds(900));
    }

    @Override public String toString() { return "SessionPrincipal[private]"; }
}
