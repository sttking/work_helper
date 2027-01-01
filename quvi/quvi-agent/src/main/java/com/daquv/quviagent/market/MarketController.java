package com.daquv.quviagent.market;

import java.util.Optional;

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

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.MarketApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 계약 {@code web-agent/market-*} 의 면 — 마켓을 읽고, 앱·skill 을 올리고, 고르고, revision·수정 제안·유지 담당을 다룬다. 쓸 수 있는 계정이면
 * 누구나 읽고 올리고 고른다. 거절은 모두 감사에 한 줄 남는다.
 *
 * <p>⛔ 사람을 가리키는 인자는 넘기기·정하기의 받는 사람뿐이다 — 행위자는 인증된 사람이다.
 */
@RestController
class MarketController {

    private static final String BASE = "/api/market";
    private static final String ITEM = BASE + "/{id}";

    private final ObjectProvider<IdentityVerifier> identity;
    private final Market market;
    private final MarketAccess access;

    MarketController(ObjectProvider<IdentityVerifier> identity, Market market, MarketAccess access) {
        this.identity = identity;
        this.market = market;
        this.access = access;
    }

    @GetMapping(BASE)
    ResponseEntity<?> overview(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return as(auth, "market", me -> noStore(market.overview(me)));
    }

    @GetMapping(ITEM + "/revisions")
    ResponseEntity<?> revisions(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("id") String id) {
        return as(auth, "market", me -> noStore(market.revisions(MarketAccess.itemId(id))));
    }

    @GetMapping(ITEM + "/revisions/{number}")
    ResponseEntity<?> revision(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String id, @PathVariable("number") String number) {
        return as(auth, "market", me -> noStore(market.revision(MarketAccess.itemId(id), MarketAccess.number(number))));
    }

    @GetMapping(ITEM + "/proposals")
    ResponseEntity<?> proposals(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("id") String id) {
        return as(auth, "market", me -> noStore(market.proposals(MarketAccess.itemId(id))));
    }

    // ===== 올리기 =====

    @PostMapping(path = BASE + "/apps", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> putUpApp(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @RequestBody MarketApi.AppPutUp body) {
        return as(auth, MarketAccess.putUpTarget(MarketKind.APP), me -> {
            if (body.app() != null && body.appId() != null) {
                throw MarketRefused.invalid("market.invalidValue", "app or appId, not both");
            }
            return ResponseEntity.ok(body.appId() != null ? market.putUpOwnApp(me, body.appId(), body.requirements())
                    : market.putUpApp(me, body.app(), body.requirements()));
        });
    }

    @PostMapping(path = BASE + "/skills", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> putUpSkill(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @RequestBody MarketApi.SkillPutUp body) {
        return as(auth, MarketAccess.putUpTarget(MarketKind.SKILL),
                me -> ResponseEntity.ok(market.putUpSkill(me, body.itemId(), body.requirements())));
    }

    // ===== 구독 =====

    @PostMapping(path = ITEM + "/pick", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> pick(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id, @RequestBody MarketApi.PickInput body) {
        return as(auth, MarketAccess.target(id), me -> ResponseEntity.ok(market.pick(me, MarketAccess.itemId(id), body.alias(), body.revision())));
    }

    @PostMapping(ITEM + "/pick/delete")
    ResponseEntity<?> unpick(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id) {
        return as(auth, MarketAccess.target(id), me -> ResponseEntity.ok(market.unpick(me, MarketAccess.itemId(id))));
    }

    @PostMapping(path = ITEM + "/pick/move", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> moveOn(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody MarketApi.PickInput body) {
        return as(auth, MarketAccess.target(id), me -> ResponseEntity.ok(market.moveOn(me, MarketAccess.itemId(id), body.revision())));
    }

    @PostMapping(path = ITEM + "/pick/follow", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> follow(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody MarketApi.FollowInput body) {
        return as(auth, MarketAccess.target(id),
                me -> ResponseEntity.ok(market.follow(me, MarketAccess.itemId(id), Boolean.TRUE.equals(body.on()))));
    }

    // ===== 유지 담당 =====

    @PostMapping(path = ITEM + "/revisions", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> save(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id, @RequestBody MarketApi.ContentInput body) {
        return as(auth, MarketAccess.target(id), me -> ResponseEntity.ok(market.save(me, MarketAccess.itemId(id), body.base(), body.note(),
                body.app(), body.description(), body.body())));
    }

    @PostMapping(path = ITEM + "/revert", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> revert(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody MarketApi.PickInput body) {
        return as(auth, MarketAccess.target(id),
                me -> ResponseEntity.ok(market.revert(me, MarketAccess.itemId(id), body.base(), body.revision())));
    }

    @PostMapping(path = ITEM + "/requirements", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> requirements(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @PathVariable("id") String id, @RequestBody MarketApi.RequirementsInput body) {
        return as(auth, MarketAccess.target(id),
                me -> ResponseEntity.ok(market.editRequirements(me, MarketAccess.itemId(id), body.requirements())));
    }

    @PostMapping(ITEM + "/delete")
    ResponseEntity<?> takeDown(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String id) {
        return as(auth, MarketAccess.target(id), me -> {
            market.takeDown(me, MarketAccess.itemId(id));
            return ResponseEntity.noContent().build();
        });
    }

    // ===== 수정 제안 =====

    @PostMapping(path = ITEM + "/proposals", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> propose(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id, @RequestBody MarketApi.ContentInput body) {
        return as(auth, MarketAccess.target(id), me -> ResponseEntity.ok(market.propose(me, MarketAccess.itemId(id), body.base(), body.note(),
                body.app(), body.description(), body.body())));
    }

    @PostMapping(ITEM + "/proposals/{number}/take")
    ResponseEntity<?> take(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id, @PathVariable("number") String number) {
        return as(auth, MarketAccess.target(id), me -> ResponseEntity.ok(market.take(me, MarketAccess.itemId(id), MarketAccess.number(number))));
    }

    @PostMapping(ITEM + "/proposals/{number}/decline")
    ResponseEntity<?> decline(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id, @PathVariable("number") String number) {
        return as(auth, MarketAccess.target(id), me -> ResponseEntity.ok(market.decline(me, MarketAccess.itemId(id), MarketAccess.number(number))));
    }

    @PostMapping(ITEM + "/proposals/{number}/withdraw")
    ResponseEntity<?> withdraw(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String id, @PathVariable("number") String number) {
        return as(auth, MarketAccess.target(id), me -> ResponseEntity.ok(market.withdraw(me, MarketAccess.itemId(id), MarketAccess.number(number))));
    }

    // ===== 유지 담당 바꾸기 =====

    @PostMapping(path = ITEM + "/handover", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> handOver(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("id") String id, @RequestBody MarketApi.PersonInput body) {
        return as(auth, MarketAccess.target(id), me -> ResponseEntity.ok(market.handOver(me, MarketAccess.itemId(id), body.to())));
    }

    @PostMapping(path = ITEM + "/handover/answer", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> answer(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody MarketApi.AnswerInput body) {
        return as(auth, MarketAccess.target(id),
                me -> ResponseEntity.ok(market.answer(me, MarketAccess.itemId(id), Boolean.TRUE.equals(body.accept()))));
    }

    @PostMapping(path = ITEM + "/maintainer", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> setMaintainer(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                    @PathVariable("id") String id, @RequestBody MarketApi.PersonInput body) {
        return as(auth, MarketAccess.target(id), me -> ResponseEntity.ok(market.setMaintainer(me, MarketAccess.itemId(id), body.to())));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return error(HttpStatus.BAD_REQUEST, "market.invalidValue", "body is not valid JSON of the expected shape");
    }

    // ===== 공통 =====

    /** 신원을 확인하고 일을 한다 — 쓸 수 있는 계정인지와 거절의 감사는 {@link MarketAccess} 가 한다. */
    private ResponseEntity<?> as(String auth, String target, Work work) {
        IdentityVerifier verifier = identity.getIfAvailable();
        Optional<PersonKey> person = verifier == null ? Optional.empty() : verifier.verify(auth);
        if (person.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
        }
        try {
            return access.as(person.get().userId(), target, work::run);
        } catch (MarketRefused e) {
            return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
        }
    }

    @FunctionalInterface
    private interface Work {
        ResponseEntity<?> run(String me);
    }

    private static ResponseEntity<?> noStore(Object body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
