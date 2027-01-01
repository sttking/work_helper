package com.daquv.quviagent.apps;

import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;


/**
 * Where an old report address goes: the app the report was moved to, for a person who sees that app. A report not moved,
 * moved to an app this person does not see, or a malformed id is the same 404 — the answer never says that a report the
 * person cannot open was moved, or to which app.
 */
@RestController
class ReportMovesController {

    private final ObjectProvider<IdentityVerifier> identity;
    private final ReportConversions conversions;
    private final AppStore store;

    ReportMovesController(ObjectProvider<IdentityVerifier> identity, ReportConversions conversions, AppStore store) {
        this.identity = identity;
        this.conversions = conversions;
        this.store = store;
    }

    @GetMapping("/api/report-moves/{reportId}")
    ResponseEntity<?> appOf(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("reportId") String reportId) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (!reportId.matches("[1-9][0-9]{0,17}")) {
            return notMoved();
        }
        Optional<String> appId = conversions.appOf(Long.parseLong(reportId))
                .filter(id -> store.visibleTo(person.get()).stream().anyMatch(app -> app.id().equals(id)));
        return appId.<ResponseEntity<?>>map(id -> ResponseEntity.ok(Map.of("appId", id))).orElseGet(ReportMovesController::notMoved);
    }

    private Optional<PersonKey> person(String auth) {
        IdentityVerifier verifier = identity.getIfAvailable();
        return verifier == null ? Optional.empty() : verifier.verify(auth);
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
    }

    private static ResponseEntity<ErrorEnvelope> notMoved() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope("report.notMoved", "no app this person can open was moved from this report", null, null));
    }
}
