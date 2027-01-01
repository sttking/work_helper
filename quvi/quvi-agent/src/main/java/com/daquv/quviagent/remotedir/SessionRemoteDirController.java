package com.daquv.quviagent.remotedir;

import java.util.List;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.words.Words;

/**
 * 후보 목록과 대화의 원격 서버 설정 API(RD-C1):
 * <ul>
 *   <li>{@code GET /api/remote-candidates}</li>
 *   <li>{@code GET /api/sessions/{id}/remote-dirs}</li>
 *   <li>{@code POST /api/sessions/{id}/remote-dirs}</li>
 * </ul>
 */
@RestController
class SessionRemoteDirController {

    private final IdentityVerifier identity;
    private final SessionStore sessions;
    private final SessionRemoteDirs remoteDirs;

    SessionRemoteDirController(IdentityVerifier identity, SessionStore sessions, SessionRemoteDirs remoteDirs) {
        this.identity = identity;
        this.sessions = sessions;
        this.remoteDirs = remoteDirs;
    }

    public record CandidatesResponse(List<SessionRemoteDirs.Candidate> candidates) {}

    public record AddRequest(String alias, String host, String dir) {}

    /** What the app's picker and the card that opens it read: the attached servers, and whether the maker's app is linked. */
    public record ReadResponse(boolean linked, List<SessionRemoteDirs.AttachedDir> dirs) {
    }

    public record MutationOkResponse(boolean ok) {
    }

    public record MutationFailResponse(boolean ok, String reason) {}

    @GetMapping("/api/remote-candidates")
    ResponseEntity<?> candidates(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
        }
        return noStore(new CandidatesResponse(remoteDirs.candidates(person.get().ownerId())));
    }

    @GetMapping("/api/sessions/{id}/remote-dirs")
    ResponseEntity<?> read(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
        }
        Optional<SessionStore.SessionInfo> session = sessions.find(id, person.get().ownerId());
        if (session.isEmpty()) {
            return error(HttpStatus.NOT_FOUND, "session.notFound", "no such session");
        }
        SessionRemoteDirs.RemoteDirsState state = remoteDirs.state(id, session.get().ownerId());
        return noStore(new ReadResponse(state.linked(), state.dirs()));
    }

    @PostMapping(path = "/api/sessions/{id}/remote-dirs", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> add(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                          @PathVariable("id") String id, @RequestBody(required = false) AddRequest body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
        }
        Optional<SessionStore.SessionInfo> session = sessions.find(id, person.get().ownerId());
        if (session.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                    .body(new MutationFailResponse(false, Words.say("dirs.noConversation")));
        }
        if (!person.get().ownerId().equals(session.get().ownerId())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                    .body(new MutationFailResponse(false, Words.say("dirs.makerOnly")));
        }
        if (body == null) {
            return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
                    .body(new MutationFailResponse(false, Words.say("dirs.emptyBody")));
        }
        SessionRemoteDirs.MutationResult result = remoteDirs.add(id, session.get().ownerId(), body.alias(), body.host(), body.dir());
        return changed(id, result);
    }

    // Signalled once the change is committed: a card that opened the app's picker, on any instance, reads the list again.
    private ResponseEntity<?> changed(String id, SessionRemoteDirs.MutationResult result) {
        if (!result.ok()) {
            return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
                    .body(new MutationFailResponse(false, result.reason()));
        }
        sessions.markListChanged(id);
        return noStore(new MutationOkResponse(true));
    }

    private static ResponseEntity<?> noStore(Object body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(new ErrorEnvelope(code, message, null, null));
    }
}
