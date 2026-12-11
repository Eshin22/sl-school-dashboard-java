package lk.edupulse;

import java.security.Principal;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Values every template needs. */
@ControllerAdvice
class Globals {
    @ModelAttribute("isPrincipal")
    boolean isPrincipal(Authentication me) {
        return me != null && me.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_PRINCIPAL"));
    }

    @ModelAttribute("username")
    String username(Principal me) {
        return me == null ? "" : me.getName();
    }
}
