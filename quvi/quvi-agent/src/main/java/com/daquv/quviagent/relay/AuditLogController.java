package com.daquv.quviagent.relay;

import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * quring 의 Audit Log 를 화면이 읽는 길 — 누가 어느 줄을 읽는지는 {@link AuditLogAccess} 가 정한다. 읽을 수 없는 사람은 403 이다.
 *
 * <p>Audit Log 화면을 켠 배포({@code quvi.agent.audit-log.screen-enabled=true})에만 선다 — 꺼진 배포에는 이 경로가 없어 누구에게나
 * 404 이고, quring-web 의 메뉴는 그 답을 보고 줄을 세우지 않는다. 줄을 남기는 일과 {@link AuditLogAccess}·{@link AuditLogReader}
 * (Orchestrator 의 읽기 도구가 쓴다)는 이 설정과 상관없다.
 */
@RestController
@ConditionalOnProperty(name = "quvi.agent.audit-log.screen-enabled", havingValue = "true")
class AuditLogController {

    static final String PATH = "/api/admin/audit-log";
    private static final int DEFAULT_SIZE = 50;

    private final ObjectProvider<IdentityVerifier> identity;
    private final AuditLogAccess access;
    private final AuditLogReader reader;

    AuditLogController(ObjectProvider<IdentityVerifier> identity, AuditLogAccess access, AuditLogReader reader) {
        this.identity = identity;
        this.access = access;
        this.reader = reader;
    }

    @GetMapping(PATH)
    ResponseEntity<?> lines(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @RequestParam(value = "from", required = false) String from,
                            @RequestParam(value = "to", required = false) String to,
                            @RequestParam(value = "actor", required = false) String actor,
                            @RequestParam(value = "kind", required = false) String kind,
                            @RequestParam(value = "target", required = false) String target,
                            @RequestParam(value = "allowed", required = false) String allowed,
                            @RequestParam(value = "view", required = false) String view,
                            @RequestParam(value = "sort", required = false) String sort,
                            @RequestParam(value = "page", required = false) String page,
                            @RequestParam(value = "size", required = false) String size) {
        return read(auth, scope -> {
            AuditLogReader.Filter filter = filter(scope, from, to, actor, kind, target, allowed, view);
            int p = number(page, 0, 0, AuditLogAccess.MAX_PAGE, "page");
            int s = number(size, DEFAULT_SIZE, 1, AuditLogAccess.MAX_SIZE, "size");
            return ResponseEntity.ok(reader.page(filter, sort(sort), p, s));
        });
    }

    @GetMapping(PATH + "/counts")
    ResponseEntity<?> counts(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestParam(value = "from", required = false) String from,
                             @RequestParam(value = "to", required = false) String to,
                             @RequestParam(value = "actor", required = false) String actor,
                             @RequestParam(value = "kind", required = false) String kind,
                             @RequestParam(value = "target", required = false) String target,
                             @RequestParam(value = "allowed", required = false) String allowed) {
        return read(auth, scope -> ResponseEntity.ok(reader.counts(filter(scope, from, to, actor, kind, target, allowed,
                null))));
    }

    // 사람부터 보고 값은 그 뒤에 본다 — 읽을 수 없는 사람에게 어느 값이 틀렸는지 알려 주지 않는다.
    private ResponseEntity<?> read(String auth, Function<AuditLogReader.Scope, ResponseEntity<?>> answer) {
        IdentityVerifier verifier = identity.getIfAvailable();
        Optional<PersonKey> person = verifier == null ? Optional.empty() : verifier.verify(auth);
        if (person.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
        }
        Optional<AuditLogReader.Scope> scope = access.scopeOf(person.get().userId());
        if (scope.isEmpty()) {
            return error(HttpStatus.FORBIDDEN, "auth.forbidden", AuditLogAccess.REFUSED);
        }
        try {
            return answer.apply(scope.get());
        } catch (Invalid e) {
            return error(HttpStatus.BAD_REQUEST, "request.invalid", e.getMessage());
        }
    }

    private static AuditLogReader.Filter filter(AuditLogReader.Scope scope, String from, String to, String actor,
                                                String kind, String target, String allowed, String view) {
        Instant start = instant(from, "from");
        Instant end = instant(to, "to");
        if (start != null && end != null && !start.isBefore(end)) {
            throw new Invalid("from must be before to");
        }
        return new AuditLogReader.Filter(scope, start, end, fragment(actor, "actor"), kind(kind),
                fragment(target, "target"), allowed(allowed), changes(view));
    }

    private static Instant instant(String value, String name) {
        if (blank(value)) {
            return null;
        }
        try {
            return Instant.ofEpochMilli(Long.parseLong(value.strip()));
        } catch (NumberFormatException e) {
            throw new Invalid(name + " is epoch milliseconds");
        }
    }

    // "<열>[,asc|desc]" — 방향을 빼면 asc 다. 없으면 최신 줄이 먼저다.
    private static AuditLogReader.Sort sort(String value) {
        if (blank(value)) {
            return AuditLogReader.Sort.NEWEST_FIRST;
        }
        String[] parts = value.strip().split(",", -1);
        String dir = parts.length > 1 ? parts[1].strip() : "asc";
        try {
            if (parts.length > 2 || !(dir.equals("asc") || dir.equals("desc"))) {
                throw new IllegalArgumentException();
            }
            return new AuditLogReader.Sort(AuditLogReader.Column.valueOf(parts[0].strip().toUpperCase(Locale.ROOT)),
                    dir.equals("asc"));
        } catch (IllegalArgumentException e) {
            throw new Invalid("sort is one of time, actor, action, target, allowed, then ,asc or ,desc");
        }
    }

    private static String fragment(String value, String name) {
        if (blank(value)) {
            return null;
        }
        String v = value.strip();
        if (v.length() > AuditLogAccess.MAX_FRAGMENT) {
            throw new Invalid(name + " is at most " + AuditLogAccess.MAX_FRAGMENT + " characters");
        }
        return v;
    }

    private static AuditKind kind(String value) {
        if (blank(value)) {
            return null;
        }
        try {
            return AuditKind.valueOf(value.strip());
        } catch (IllegalArgumentException e) {
            throw new Invalid("kind is one of " + Arrays.toString(AuditKind.values()));
        }
    }

    private static Boolean allowed(String value) {
        if (blank(value)) {
            return null;
        }
        return switch (value.strip()) {
            case "true" -> Boolean.TRUE;
            case "false" -> Boolean.FALSE;
            default -> throw new Invalid("allowed is true or false");
        };
    }

    private static boolean changes(String value) {
        if (blank(value) || "changes".equals(value.strip())) {
            return true;
        }
        if ("all".equals(value.strip())) {
            return false;
        }
        throw new Invalid("view is changes or all");
    }

    private static int number(String value, int fallback, int min, int max, String name) {
        if (blank(value)) {
            return fallback;
        }
        try {
            int n = Integer.parseInt(value.strip());
            if (n < min || n > max) {
                throw new Invalid(name + " is " + min + " to " + max);
            }
            return n;
        } catch (NumberFormatException e) {
            throw new Invalid(name + " is a number");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static final class Invalid extends RuntimeException {
        Invalid(String message) {
            super(message, null, false, false);
        }
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
