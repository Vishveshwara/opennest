package in.opennest.identity.internal.web;

import java.time.Clock;
import in.opennest.identity.internal.persistence.GoogleLinks;
import org.springframework.beans.factory.ObjectProvider;
import in.opennest.identity.internal.persistence.AccountProfile;
import in.opennest.identity.internal.persistence.AccountStore;
import in.opennest.identity.internal.security.SessionPrincipal;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "opennest.identity.sessions-enabled", havingValue = "true")
class AccountController {
    private final AccountStore accounts;
    private final Clock clock;
    private final GoogleLinks google;
    AccountController(AccountStore accounts, Clock clock, ObjectProvider<GoogleLinks> provider) {
        this.google = provider.getIfAvailable();
        this.accounts = accounts;
        this.clock = clock;
    }

    @GetMapping("/api/v1/auth/csrf")
    ResponseEntity<CsrfResponse> csrf(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new CsrfResponse(token.getToken(), token.getHeaderName()));
    }

    public record GoogleStatus(boolean enabled, boolean linked, boolean canManage) {}

    @GetMapping("/api/v1/auth/google")
    GoogleStatus google(@AuthenticationPrincipal SessionPrincipal principal) {
        if (google == null || principal == null) return new GoogleStatus(google != null, false, false);
        return new GoogleStatus(true, google.current(principal.userId()).isPresent(), principal.recent(clock.instant()));
    }

    @GetMapping("/api/v1/users/me")
    ResponseEntity<AccountProfile> me(@AuthenticationPrincipal SessionPrincipal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(accounts.profile(principal.userId()));
    }

    record CsrfResponse(String token, String headerName) {
        @Override public String toString() { return "CsrfResponse[private]"; }
    }
}
