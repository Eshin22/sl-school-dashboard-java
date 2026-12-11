package lk.edupulse;

import jakarta.servlet.http.HttpServletRequest;
import java.util.stream.Collectors;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.authentication.event.LogoutSuccessEvent;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Writes the append-only audit_log table: requests, sign-in events and mark changes. */
@Component
public class Audit {
    private final JdbcTemplate db;

    public Audit(JdbcTemplate db) {
        this.db = db;
    }

    private static String cut(String s, int max) {
        return s == null ? "" : s.length() > max ? s.substring(0, max) : s;
    }

    private void write(String user, String action, HttpServletRequest req, Integer status, String details) {
        try {
            db.update("insert into audit_log (username, action, method, path, status, ip, details) values (?, ?, ?, ?, ?, ?, ?)",
                    cut(user, 150), cut(action, 200), req == null ? "" : cut(req.getMethod(), 8),
                    req == null ? "" : cut(req.getRequestURI(), 200), status,
                    req == null ? null : req.getRemoteAddr(), cut(details, 1000));
        } catch (RuntimeException e) { // a logging fault must not break the page
            org.slf4j.LoggerFactory.getLogger(Audit.class).error("audit log write failed", e);
        }
    }

    private static HttpServletRequest current() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a ? a.getRequest() : null;
    }

    public void request(HttpServletRequest req, int status) {
        var me = SecurityContextHolder.getContext().getAuthentication();
        // never log secrets or free text about children
        var details = req.getParameterMap().entrySet().stream()
                .filter(e -> !e.getKey().matches("_csrf|password|current|next|note|support|guardian_phone|s\\d+"))
                .map(e -> e.getKey() + "=" + String.join(",", e.getValue()))
                .collect(Collectors.joining("; "));
        var kind = req.getMethod().equals("POST") ? "Change: " : "View: ";
        write(me == null ? "anonymous" : me.getName(), kind + req.getRequestURI(), req, status, details);
    }

    public void change(String action, String details) {
        write(SecurityContextHolder.getContext().getAuthentication().getName(), action, current(), null, details);
    }

    @EventListener
    void signedIn(AuthenticationSuccessEvent e) {
        write(e.getAuthentication().getName(), "Sign in", current(), null, "");
    }

    @EventListener
    void failed(AbstractAuthenticationFailureEvent e) {
        write(e.getAuthentication().getName(), "Failed sign in", current(), null, "");
    }

    @EventListener
    void signedOut(LogoutSuccessEvent e) {
        write(e.getAuthentication().getName(), "Sign out", current(), null, "");
    }
}
