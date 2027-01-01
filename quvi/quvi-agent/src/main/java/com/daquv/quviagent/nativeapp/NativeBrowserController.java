package com.daquv.quviagent.nativeapp;

import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.NativeApi.BrowserInfo;
import com.daquv.quviagent.issuer.AuthCookies;

/**
 * {@code GET /native/browser} — whether the sign-in cookie an installed app sends is live, answered without moving the session's
 * idle clock. The path names the browser desktop apps before this one could draw.
 *
 * <p>Trap: installed apps up to 0.4.1 decide by this answer alone that their person is signed in. A 404 is no answer to them, so
 * they would never open their link to the server: remove this only when none of them is left.
 */
@RestController
class NativeBrowserController {

    private final LoginSessions sessions;
    private final Accounts accounts;

    NativeBrowserController(LoginSessions sessions, Accounts accounts) {
        this.sessions = sessions;
        this.accounts = accounts;
    }

    @GetMapping("/native/browser")
    ResponseEntity<?> read(@CookieValue(value = AuthCookies.LOGIN, required = false) String login) {
        Optional<String> person = sessions.peek(login).filter(id -> accounts.usable(id).isPresent());
        if (person.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope("auth.required", "sign in first", false, null));
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(new BrowserInfo(true));
    }
}
