package com.daquv.quviagent.settings;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.store.SessionStore;

/**
 * 이 사람의 대화 화면에, 그 대화가 선 Universe 에서 어느 자리가 서는가 — 하한선이 아니라 해소된 참/거짓만 나간다. 화면이 하한선을 따로 풀면 판정이 두 벌이 되어
 * 갈린 쪽이 화면일 때 안 보여야 할 자리가 보인다. 화면의 판정은 보이는 것만 정하고, SQL 을 돌리는 길은 agent 가 같은 하한선으로 막는다.
 */
@RestController
class ChatSurfaceController {

    private static final String PATH = "/api/chat-surfaces";

    private final IdentityVerifier identity;
    private final Accounts accounts;
    private final ChatSurfaceFloors floors;
    private final SessionStore store;

    ChatSurfaceController(IdentityVerifier identity, Accounts accounts, ChatSurfaceFloors floors, SessionStore store) {
        this.identity = identity;
        this.accounts = accounts;
        this.floors = floors;
        this.store = store;
    }

    @GetMapping(PATH)
    ResponseEntity<?> mine(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestParam(value = "sessionId", required = false) String sessionId,
                           @RequestParam(value = "universeId", required = false) Long universeId) {
        PersonKey person = identity.verify(auth).orElse(null);
        if (person == null) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
        }
        Account account = accounts.usable(person.userId()).orElse(null);
        if (account == null) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
        }
        // 대화가 있으면 그 대화가 선 Universe, 아직 없으면 열려는 Universe(그 사람의 것이어야 한다), 둘 다 없으면 기본 Universe.
        Long universe = null;
        if (sessionId != null) {
            if (store.find(sessionId, person.userId()).isEmpty()) {
                return error(HttpStatus.NOT_FOUND, "session.notFound", "no such session");
            }
            universe = store.universe(sessionId).orElse(ChatSurfaceFloors.NO_UNIVERSE);
        } else if (universeId != null) {
            if (!account.universeIds().contains(universeId)) {
                return error(HttpStatus.FORBIDDEN, "universe.notYours", "not one of your Universes");
            }
            universe = universeId;
        }
        Map<String, Boolean> open = new LinkedHashMap<>();
        floors.admits(account, universe).forEach((surface, admitted) -> open.put(surface.key(), admitted));
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new DeploymentSettingsApi.MyChatSurfaces(open));
    }

    private static ResponseEntity<?> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
