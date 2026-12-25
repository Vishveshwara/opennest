package in.opennest.identity.internal.google;

import java.io.Serializable;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import in.opennest.common.RequestFailure;
import in.opennest.identity.internal.configuration.IdentitySettings;
import in.opennest.identity.internal.persistence.GoogleLinks;
import in.opennest.identity.internal.security.SessionLogin;
import in.opennest.identity.internal.security.SessionPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(name = "OPENNEST_GOOGLE_AUTH_ENABLED", havingValue = "true")
@RequestMapping("/api/v1/auth/google")
class GoogleController {
    private static final String FLOW = "OPENNEST_GOOGLE_FLOW";
    private final GoogleClient client;
    private final GoogleLinks links;
    private final Clock clock;
    private final String realm;
    private final String frontend;
    private final StringRedisTemplate redis;
    private final HttpSessionSecurityContextRepository contexts;

    GoogleController(GoogleClient client, GoogleLinks links, Clock clock, Environment environment,
            StringRedisTemplate redis, HttpSessionSecurityContextRepository contexts) {
        this.client = client;
        this.links = links;
        this.clock = clock;
        this.realm = IdentitySettings.realm(environment);
        this.frontend = IdentitySettings.read(environment).primary().frontendOrigin();
        this.redis = redis;
        this.contexts = contexts;
    }

    private record Flow(OAuth2AuthorizationRequest authorization, SessionPrincipal principal, UUID previous) implements Serializable {
        @Override public String toString() { return "Flow[private]"; }
    }

    record Start(String url) {
        @Override public String toString() { return "Start[private]"; }
    }

    @PostMapping("/login")
    Start login(@AuthenticationPrincipal SessionPrincipal principal, HttpSession session) {
        if (principal != null) throw new RequestFailure(RequestFailure.Kind.CONFLICT);
        return start(session, null, null);
    }

    @PostMapping("/link")
    Start link(@AuthenticationPrincipal SessionPrincipal principal, HttpSession session) {
        if (current(principal) != null) throw new RequestFailure(RequestFailure.Kind.CONFLICT);
        return start(session, principal, null);
    }

    @PostMapping("/replace")
    Start replace(@AuthenticationPrincipal SessionPrincipal principal, HttpSession session) {
        UUID previous = current(principal);
        if (previous == null) throw new RequestFailure(RequestFailure.Kind.CONFLICT);
        return start(session, principal, previous);
    }

    record Unlinked(boolean signedOut) {}

    @PostMapping("/unlink")
    Unlinked unlink(@AuthenticationPrincipal SessionPrincipal principal, HttpServletRequest request, HttpServletResponse response) {
        links.unlink(principal.userId(), current(principal));
        request.getSession().removeAttribute(FLOW);
        if (principal.googleLinkId() == null) return new Unlinked(false);
        new SecurityContextLogoutHandler().logout(request, response, SecurityContextHolder.getContext().getAuthentication());
        return new Unlinked(true);
    }

    private UUID current(SessionPrincipal principal) {
        if (!principal.recent(clock.instant())) throw new RequestFailure(RequestFailure.Kind.FORBIDDEN);
        UUID previous = links.current(principal.userId()).orElse(null);
        if (principal.googleLinkId() != null && !principal.googleLinkId().equals(previous))
            throw new RequestFailure(RequestFailure.Kind.CONFLICT);
        return previous;
    }

    private Start start(HttpSession session, SessionPrincipal principal, UUID previous) {
        var authorization = client.start();
        session.setAttribute(FLOW, new Flow(authorization, principal, previous));
        redis.opsForValue().set(key(authorization.getState()), "pending", Duration.ofMinutes(5));
        return new Start(authorization.getAuthorizationRequestUri());
    }

    private String key(String state) { return "opennest:" + realm + ":google:" + state; }

    @GetMapping("/callback")
    ResponseEntity<Void> callback(@AuthenticationPrincipal SessionPrincipal principal,
            HttpServletRequest request, HttpServletResponse response) {
        var session = request.getSession(false);
        String failure = principal == null ? "/login?google=failed" : "/account?google=failed";
        if (session == null || !(session.getAttribute(FLOW) instanceof Flow flow)
                || !flow.authorization().getState().equals(single(request, "state"))
                || !Objects.equals(flow.principal(), principal)
                || !"pending".equals(redis.opsForValue().getAndDelete(key(flow.authorization().getState()))))
            return redirect(failure);
        session.removeAttribute(FLOW);
        String code = single(request, "code");
        if (code == null || code.isBlank() || request.getParameter("error") != null) return redirect(failure);
        String subject;
        try {
            subject = client.subject(flow.authorization(), code);
        } catch (RuntimeException rejected) {
            return redirect(failure);
        }
        if (principal != null) {
            if (!principal.recent(clock.instant())) return redirect(failure);
            UUID linkId;
            try {
                linkId = links.link(principal.userId(), flow.previous(), subject);
            } catch (RequestFailure conflict) {
                return redirect(failure);
            }
            if (principal.googleLinkId() != null)
                SessionLogin.save(new SessionPrincipal(principal.userId(), realm, principal.authenticatedAt(), linkId),
                        contexts, request, response, () -> {});
            return redirect("/account?google=linked");
        }
        var match = links.find(subject);
        if (match.isEmpty()) return redirect("/login?google=unlinked");
        var link = match.orElseThrow();
        SessionLogin.save(new SessionPrincipal(link.userId(), realm, clock.instant(), link.linkId()),
                contexts, request, response, () -> {});
        return redirect("/login?google=success");
    }

    private static String single(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        return values == null || values.length != 1 ? null : values[0];
    }

    private ResponseEntity<Void> redirect(String path) {
        return ResponseEntity.status(303).header("Referrer-Policy", "no-referrer").location(URI.create(frontend + path)).build();
    }
}
