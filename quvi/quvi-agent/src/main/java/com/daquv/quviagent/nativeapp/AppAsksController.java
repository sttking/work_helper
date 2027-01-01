package com.daquv.quviagent.nativeapp;

import java.util.Optional;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.coordination.InstanceKey;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/** {@link AppAsks} for the person's own page, and for the other instance when the app is linked here. */
@RestController
class AppAsksController {

    static final String PATH = "/api/desktop-asks";
    static final String PEER_PATH = "/internal/instance/desktop-asks";

    private final IdentityVerifier identity;
    private final InstanceKey key;
    private final AppAsks asks;

    AppAsksController(IdentityVerifier identity, InstanceKey key, AppAsks asks) {
        this.identity = identity;
        this.key = key;
        this.asks = asks;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> ask(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization, @RequestBody AppAsks.Ask ask) {
        Optional<PersonKey> person = identity.verify(authorization);
        if (person.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ErrorEnvelope(AuthRejected.NOT_SIGNED_IN, "identity token required", null, null));
        }
        if (!ask.known()) {
            return ResponseEntity.badRequest().body(new ErrorEnvelope("request.invalid", "what, and for mark and write the window and its button or text, are required", null, null));
        }
        return told(asks.ask(person.get().userId(), ask));
    }

    @PostMapping(path = PEER_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> askedByPeer(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                                  @RequestParam("user") String user, @RequestBody AppAsks.Ask ask) {
        if (!key.matches(authorization)) {
            return ResponseEntity.status(key.isSet() ? 401 : 404).build();
        }
        return told(asks.here(user, ask));
    }

    private static ResponseEntity<AppAsks.Answer> told(AppAsks.Answer answer) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(answer);
    }
}
