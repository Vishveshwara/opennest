package in.opennest.identity.internal.security;

import java.util.List;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;

public final class SessionLogin {
    private SessionLogin() {}

    public static void save(SessionPrincipal principal, HttpSessionSecurityContextRepository contexts,
            HttpServletRequest request, HttpServletResponse servletResponse, Runnable afterRotation) {
        var local = UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority("ROLE_USER")));
        try {
            request.changeSessionId();
            new CsrfAuthenticationStrategy(new HttpSessionCsrfTokenRepository()).onAuthentication(local, request, servletResponse);
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(local);
            SecurityContextHolder.setContext(context);
            afterRotation.run();
            contexts.saveContext(context, request, servletResponse);
        } catch (RuntimeException failure) {
            new SecurityContextLogoutHandler().logout(request, servletResponse, local);
            throw failure;
        }
    }
}
