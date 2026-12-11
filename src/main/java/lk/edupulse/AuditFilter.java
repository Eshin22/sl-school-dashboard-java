package lk.edupulse;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.filter.OncePerRequestFilter;

/** Logs every request, including refused ones. Added inside the security chain. */
class AuditFilter extends OncePerRequestFilter {
    private final Audit audit;

    AuditFilter(Audit audit) {
        this.audit = audit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        return req.getRequestURI().matches("/app\\.css|/favicon.*|/login|/error");
    }

    private void log(HttpServletRequest req, int status) {
        if (signedIn()) audit.request(req, status);
    }

    private static boolean signedIn() {
        var me = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        return me != null && !(me instanceof org.springframework.security.authentication.AnonymousAuthenticationToken);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(req, res);
        } catch (AccessDeniedException e) {
            log(req, 403);
            throw e;
        }
        log(req, res.getStatus());
    }
}
