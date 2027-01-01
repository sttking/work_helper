package com.daquv.quviagent.apps;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.AppsApi.AppFileSaveRequest;
import com.daquv.quviagent.contract.AppsApi.AppToolCallRequest;
import com.daquv.quviagent.contract.AppsApi.AppToolCallResult;
import com.daquv.quviagent.contract.AppsApi.PageFileCall;
import com.daquv.quviagent.contract.AppsApi.PageFileFormats;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 계약 {@code web-agent/app-tool-call-*}·{@code app-file-save-request} 의 면 — 앱의 {@code tools/call} 과, 호스트가 앱 대신
 * 저장하는 파일의 감사 한 줄을 앱의 호스트가 로그인한 사람으로 보낸다. 사람은 {@link IdentityVerifier} 가 검증한 토큰에서만 오고,
 * 앱은 경로의 id 다(감사에 남는다). {@code page-file-*} 는 콘솔이 제 화면의 페이지를 파일로 바꾸는 부름이다({@link PageFiles}).
 */
@RestController
class AppToolsController {

    // The data surface's tools that run a Data Endpoint by its id: the one that may also run a write, and the one that only reads.
    private static final Set<String> DATA_ENDPOINT_TOOLS = Set.of("CallDataEndpoint", "ReadDataEndpoint");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}");
    // The subtype's length is the registry's own limit (RFC 6838): a presentation's is 61 characters.
    private static final Pattern MIME_TYPE = Pattern.compile("[a-z]{1,20}/[a-z0-9][a-z0-9.+-]{0,126}");

    private final ObjectProvider<IdentityVerifier> identity;
    private final ObjectProvider<AppToolCalls> calls;
    private final AuditLog audit;
    private final AppStore store;
    private final AppManifests manifests;
    private final PageFiles pageFiles;

    AppToolsController(ObjectProvider<IdentityVerifier> identity, ObjectProvider<AppToolCalls> calls, AuditLog audit,
                       AppStore store, AppManifests manifests, PageFiles pageFiles) {
        this.identity = identity;
        this.calls = calls;
        this.audit = audit;
        this.store = store;
        this.manifests = manifests;
        this.pageFiles = pageFiles;
    }

    @PostMapping(path = "/api/apps/{id}/tool-calls", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> call(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String app, @RequestBody AppToolCallRequest body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (!AppManifest.ID.matcher(app).matches() || body == null || body.server() == null || body.name() == null
                || !NAME.matcher(body.server()).matches() || !NAME.matcher(body.name()).matches()
                || (body.arguments() != null && !body.arguments().isNull() && !body.arguments().isObject())) {
            return invalid("server and name are required, and arguments must be an object");
        }
        AppToolCalls.Decision decision = null;
        if (body.confirmation() != null) {
            if ("approve".equals(body.decision())) {
                decision = AppToolCalls.Decision.APPROVE;
            } else if ("reject".equals(body.decision())) {
                decision = AppToolCalls.Decision.REJECT;
            } else {
                return invalid("a confirmation needs a decision: approve or reject");
            }
        } else if (body.decision() != null) {
            return invalid("a decision needs its confirmation");
        }
        AppToolCalls door = calls.getIfAvailable();
        if (door == null) {
            return error(HttpStatus.NOT_FOUND, "appTool.notFound", "this deployment attaches no MCP server to apps");
        }
        Map<String, Object> args = arguments(body.arguments());
        Optional<String> refusal = undeclaredEndpoint(app, body.name(), args);
        if (refusal.isPresent()) {
            return ResponseEntity.ok(new AppToolCallResult("error", refusal.get(), null, null, null, null, null));
        }
        String userId = person.get().userId();
        AppToolCalls.Outcome outcome = decision == null
                ? door.call(userId, app, body.server(), body.name(), args)
                : door.answer(userId, app, body.server(), body.name(), args, body.confirmation(), decision);
        return answer(outcome);
    }

    @GetMapping(path = "/api/page-files/formats")
    ResponseEntity<?> pageFileFormats(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = person(auth);
        return person.isEmpty() ? unauthorized() : ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new PageFileFormats(pageFiles.formats(person.get().userId())));
    }

    @PostMapping(path = "/api/page-files/calls", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> pageFile(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @RequestBody PageFileCall body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (body == null || body.name() == null || !NAME.matcher(body.name()).matches()
                || (body.app() != null && !AppManifest.ID.matcher(body.app()).matches())
                || body.arguments() == null || !body.arguments().isObject()) {
            return invalid("name is required, and arguments must be an object");
        }
        return answer(pageFiles.call(person.get().userId(), body.app(), body.name(), arguments(body.arguments())));
    }

    // The host already refuses a Data Endpoint its app's manifest does not list; this is the same refusal where a call is
    // authorised, so a host that mis-judged is not the only door. An app this agent does not hold (the product's own, which the
    // console holds) declares none here, and one whose manifest cannot be read is refused rather than let through.
    private Optional<String> undeclaredEndpoint(String app, String tool, Map<String, Object> args) {
        if (!DATA_ENDPOINT_TOOLS.contains(tool)) {
            return Optional.empty();
        }
        List<String> declared;
        try {
            declared = store.liveApp(app).flatMap(view -> manifests.of(view.bundleHash())).map(AppManifest::dataEndpoints)
                    .orElse(List.of());
        } catch (RuntimeException e) {
            return Optional.of("this app's manifest could not be read, so it may not call a Data Endpoint");
        }
        Object endpointId = args.get("endpointId");
        if (declared.isEmpty() || (endpointId instanceof String id && declared.contains(id))) {
            return Optional.empty();
        }
        return Optional.of("Data Endpoint not declared in this app's manifest: "
                + (endpointId instanceof String id ? id : "(none)"));
    }

    // The host saves only after this answers: a save that left no line would be the one app act the Audit Log cannot show.
    @PostMapping(path = "/api/apps/{id}/file-saves", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> fileSave(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String app, @RequestBody AppFileSaveRequest body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (!AppManifest.ID.matcher(app).matches() || body == null || body.mimeType() == null
                || !MIME_TYPE.matcher(body.mimeType()).matches() || body.bytes() == null || body.bytes() < 0) {
            return invalid("mimeType must be a media type and bytes a size");
        }
        int bytes = (int) Math.min(body.bytes(), Integer.MAX_VALUE);
        boolean recorded = audit.recorded(new AuditEntry(Instant.now(), null, null, person.get().userId(),
                AuditEntry.Action.FILE_SAVED, "file:" + body.mimeType(), null, "OK", null, bytes, app));
        if (!recorded) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "appFile.notRecorded", "the file save could not be recorded");
        }
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return invalid("body is not valid JSON of the expected shape");
    }

    private Optional<PersonKey> person(String auth) {
        IdentityVerifier verifier = identity.getIfAvailable();
        return verifier == null ? Optional.empty() : verifier.verify(auth);
    }

    private static ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON).body(envelope("auth.required", "identity token required"));
    }

    private static ResponseEntity<?> answer(AppToolCalls.Outcome outcome) {
        if (outcome instanceof AppToolCalls.Outcome.Done done) {
            return ResponseEntity.ok(new AppToolCallResult("done", done.text(), done.structured(), null, null, null, null));
        }
        if (outcome instanceof AppToolCalls.Outcome.Refused refused) {
            return ResponseEntity.ok(new AppToolCallResult("error", refused.text(), null, null, null, null, null));
        }
        if (outcome instanceof AppToolCalls.Outcome.Confirm confirm) {
            return ResponseEntity.ok(new AppToolCallResult("confirm", null, null, confirm.confirmation(),
                    confirm.summary(), confirm.asker(), confirm.expiresIn()));
        }
        if (outcome instanceof AppToolCalls.Outcome.Rejected) {
            return ResponseEntity.ok(new AppToolCallResult("rejected", "The person rejected this. Nothing was written.",
                    null, null, null, null, null));
        }
        if (outcome instanceof AppToolCalls.Outcome.ConfirmationExpired) {
            return ResponseEntity.ok(new AppToolCallResult("expired", "The time to answer passed. The person neither "
                    + "approved nor rejected this. Nothing was written.", null, null, null, null, null));
        }
        if (outcome instanceof AppToolCalls.Outcome.ActionRequired action) {
            return ResponseEntity.ok(new AppToolCallResult("actionRequired", action.message(), null, null, null, null, null));
        }
        if (outcome instanceof AppToolCalls.Outcome.NotFound notFound) {
            return error(HttpStatus.NOT_FOUND, "appTool.notFound", notFound.message());
        }
        if (outcome instanceof AppToolCalls.Outcome.ConfirmationInvalid) {
            return error(HttpStatus.CONFLICT, "appTool.confirmationInvalid",
                    "this confirmation is not for this call or was already used");
        }
        if (outcome instanceof AppToolCalls.Outcome.AccountUnavailable) {
            return error(HttpStatus.FORBIDDEN, "auth.accountUnavailable", "this account cannot call tools now");
        }
        return error(HttpStatus.BAD_GATEWAY, "appTool.unavailable", ((AppToolCalls.Outcome.Unreachable) outcome).reason());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> arguments(JsonNode raw) {
        return raw == null || raw.isNull() ? Map.of() : JsonMappers.DEFAULT.convertValue(raw, Map.class);
    }

    private static ResponseEntity<ErrorEnvelope> invalid(String message) {
        return error(HttpStatus.BAD_REQUEST, "request.invalid", message);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(envelope(code, message));
    }

    private static ErrorEnvelope envelope(String code, String message) {
        return new ErrorEnvelope(code, message, null, null);
    }
}
