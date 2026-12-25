package in.opennest.identity.internal.security;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import in.opennest.common.HttpFailureResponse;
import in.opennest.identity.internal.persistence.GoogleLinks;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.filter.OncePerRequestFilter;

final class SessionPolicyFilter extends OncePerRequestFilter {
    private final String realm;
    private final Clock clock;
    private final HttpFailureResponse errors;
    private final GoogleLinks google;

    SessionPolicyFilter(String realm, Clock clock, HttpFailureResponse errors, GoogleLinks google) {
        this.google = google;
        this.realm = realm;
        this.clock = clock;
        this.errors = errors;
    }

    /**
     * Rejects invalid realms and expired authentication before dispatching the request.
     */
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()) {
            boolean valid;
            try {
                valid = authentication.getPrincipal() instanceof SessionPrincipal principal
                        && realm.equals(principal.realm()) && !principal.authenticatedAt().isAfter(clock.instant())
                        && clock.instant().isBefore(principal.authenticatedAt().plus(Duration.ofHours(24)))
                        && (principal.googleLinkId() == null || google != null && google.active(principal.userId(), principal.googleLinkId()));
            } catch (RuntimeException failure) {
                errors.write(response, failure);
                return;
            }
            if (!valid) {
                new SecurityContextLogoutHandler().logout(request, response, authentication);
                errors.write(response, 401);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
