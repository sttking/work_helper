package com.daquv.quviagent.secretcard;

import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.SecretCardApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.llm.egress.EgressHttpClient;
import com.daquv.quviagent.mcp.AttachedServers;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.OAuthClientUnnamed;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 계약 {@code web-agent/secret-card-*} 의 면 — 비밀을 사람이 치거나 한 번 보이는 카드의 페이지. 읽기는 GET, 누름은 POST 이고 모두
 * quvi-data 의 문으로 간다. 부른 사람은 신원 토큰이 정하고 그 사람의 grant 로 부른다.
 *
 * <p>함정: 요청 본문의 비밀은 이 클래스를 지나갈 뿐이다 — 로그·감사·오류 글에 싣지 않고, 본문을 읽지 못했을 때도 JSON 파서의 글(본문
 * 조각을 싣는다)을 되돌리지 않는다.
 */
@RestController
class SecretCardController {

    static final String PATH = "/api/secret-cards";
    private static final int CARD_MAX_CHARS = 8192;
    private static final String DATA_REFUSED = "data.refused";

    private final IdentityVerifier identity;
    private final SecretCardDoor door;

    @Autowired
    SecretCardController(IdentityVerifier identity, AttachedServers servers, PersonMcpTokens mcpTokens,
                         PersonRuns runs) {
        this(identity, new SecretCardDoor(servers, mcpTokens, runs, new EgressHttpClient(5_000L)));
    }

    SecretCardController(IdentityVerifier identity, SecretCardDoor door) {
        this.identity = identity;
        this.door = door;
    }

    @GetMapping(PATH)
    ResponseEntity<?> view(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestParam(value = "card", required = false) String card,
                           @RequestParam(value = "server", required = false) String server) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (!usable(card)) {
            return invalid("card is the link's card");
        }
        return answer(door.view(person.get().ownerId(), server, card), data -> new SecretCardApi.SecretCardView(
                data.get("card"), data.hasNonNull("expiresAt") ? data.get("expiresAt").asLong() : null,
                data.hasNonNull("answered") ? data.get("answered").asBoolean() : null));
    }

    @PostMapping(path = PATH + "/apply", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> apply(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @RequestBody SecretCardApi.SecretCardApplyRequest body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (body == null || !usable(body.card())) {
            return invalid("card is the link's card");
        }
        return answer(door.apply(person.get().ownerId(), body.server(), body.card(), body.secrets()),
                data -> new SecretCardApi.SecretCardApplied(data.get("result"), data.get("issued")));
    }

    @PostMapping(path = PATH + "/cancel", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> cancel(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestBody SecretCardApi.SecretCardCancelRequest body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (body == null || !usable(body.card())) {
            return invalid("card is the link's card");
        }
        return answer(door.cancel(person.get().ownerId(), body.server(), body.card()), data -> Map.of());
    }

    // 본문이 JSON 이 아닐 때 파서의 글은 본문 조각(칸에 든 값)을 싣는다 — 되돌리지 않는다.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return invalid("body is not valid JSON of the expected shape");
    }

    @FunctionalInterface
    private interface Shape {
        Object of(JsonNode data);
    }

    private static ResponseEntity<?> answer(SecretCardDoor.Result result, Shape shape) {
        if (result instanceof SecretCardDoor.Result.Ok ok) {
            JsonNode data = ok.data() == null || ok.data().isNull() ? JsonMappers.DEFAULT.createObjectNode() : ok.data();
            return ResponseEntity.ok(shape.of(data));
        }
        if (result instanceof SecretCardDoor.Result.Refused refused) {
            return error(HttpStatus.BAD_REQUEST, "secretCard.refused", refused.message(), null);
        }
        if (result instanceof SecretCardDoor.Result.Consent consent) {
            McpConsentRequired required = consent.required();
            ObjectNode details;
            try {
                details = JsonMappers.DEFAULT.createObjectNode().put("authorizeUrl", required.authorizeUrl());
            } catch (OAuthClientUnnamed e) {
                details = null;
            }
            return error(HttpStatus.FORBIDDEN, DATA_REFUSED, required.getMessage(), details);
        }
        if (result instanceof SecretCardDoor.Result.TokenRejected) {
            return error(HttpStatus.FORBIDDEN, DATA_REFUSED,
                    "The data server did not accept this account's connection. Connect the account to it again.", null);
        }
        if (result instanceof SecretCardDoor.Result.AccountUnavailable) {
            return error(HttpStatus.FORBIDDEN, "auth.accountUnavailable", "the account is not active", null);
        }
        if (result instanceof SecretCardDoor.Result.NoDoor) {
            return error(HttpStatus.NOT_FOUND, "data.notFound", "the data server of this card is not registered here", null);
        }
        return error(HttpStatus.BAD_GATEWAY, "data.unavailable", "the data server could not be reached", null);
    }

    private static boolean usable(String card) {
        return card != null && !card.isBlank() && card.length() <= CARD_MAX_CHARS;
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
    }

    private static ResponseEntity<ErrorEnvelope> invalid(String message) {
        return error(HttpStatus.BAD_REQUEST, "request.invalid", message, null);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message,
                                                       JsonNode details) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, details));
    }
}
