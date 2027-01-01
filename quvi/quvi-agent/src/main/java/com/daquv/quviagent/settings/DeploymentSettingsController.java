package com.daquv.quviagent.settings;

import java.util.Optional;
import java.util.function.Function;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 운영자가 화면에서 설정을 고치는 면 — 배포 전체의 웹 검색, Universe 별 대화 화면 자리의 하한선, 대화 보관 기간. 신원 토큰이 있는 System Admin 만
 * 읽고 고친다. 이 면은 신원을 읽고 결과를 HTTP 로 옮길 뿐이고, 문·검증·감사는 {@link DeploymentSettingsOperations} 가 한다 — 대화의
 * 설정 도구도 같은 서비스를 부른다.
 */
@RestController
class DeploymentSettingsController {

    private static final String PATH = "/api/admin/settings/web-search";
    private static final String SURFACES_PATH = "/api/admin/settings/chat-surfaces";
    private static final String RETENTION_PATH = "/api/admin/settings/conversation-retention";
    private static final String ROOMS_PATH = "/api/admin/settings/rooms";

    private static final String BRANDING_PATH = "/api/admin/settings/branding";

    private final IdentityVerifier identity;
    private final DeploymentSettingsOperations operations;

    DeploymentSettingsController(IdentityVerifier identity, DeploymentSettingsOperations operations) {
        this.identity = identity;
        this.operations = operations;
    }

    @GetMapping(PATH)
    ResponseEntity<?> view(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(operations.webSearch(person.userId())));
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> change(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestBody DeploymentSettingsApi.WebSearch body) {
        return asPerson(auth, person -> ok(operations.changeWebSearch(person.userId(), body)));
    }

    @GetMapping(SURFACES_PATH)
    ResponseEntity<?> viewChatSurfaces(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                       @RequestParam(value = "universeId", required = false) Long universeId) {
        return asPerson(auth, person -> ok(operations.chatSurfaces(person.userId(), universeId)));
    }

    @PostMapping(path = SURFACES_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> changeChatSurface(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                        @RequestBody DeploymentSettingsApi.ChatSurfaceChange body) {
        return asPerson(auth, person -> ok(operations.changeChatSurface(person.userId(), body)));
    }

    @GetMapping(RETENTION_PATH)
    ResponseEntity<?> viewConversationRetention(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(operations.conversationRetention(person.userId())));
    }

    @PostMapping(path = RETENTION_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> changeConversationRetention(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                                  @RequestBody DeploymentSettingsApi.ConversationRetention body) {
        return asPerson(auth, person -> ok(operations.changeConversationRetention(person.userId(), body.days())));
    }

    @GetMapping(ROOMS_PATH)
    ResponseEntity<?> viewRooms(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(operations.rooms(person.userId())));
    }

    @PostMapping(path = ROOMS_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> changeRooms(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @RequestBody DeploymentSettingsApi.Rooms body) {
        return asPerson(auth, person -> ok(operations.changeRooms(person.userId(), body)));
    }

    @GetMapping(BRANDING_PATH)
    ResponseEntity<?> viewBranding(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(operations.branding(person.userId())));
    }

    @PostMapping(path = BRANDING_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> changeBranding(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @RequestBody DeploymentSettingsApi.Branding body) {
        return asPerson(auth, person -> ok(operations.changeBranding(person.userId(), body)));
    }

    /** 몸이 그림의 바이트 그대로다. */
    @PostMapping(path = BRANDING_PATH + "/images/{slot}", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<?> changeBrandingImage(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                          @PathVariable("slot") String slot, @RequestBody byte[] image) {
        return asPerson(auth, person -> ok(operations.changeBrandingImage(person.userId(), slot, image)));
    }

    @PostMapping(BRANDING_PATH + "/images/{slot}/delete")
    ResponseEntity<?> clearBrandingImage(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                         @PathVariable("slot") String slot) {
        return asPerson(auth, person -> ok(operations.changeBrandingImage(person.userId(), slot, null)));
    }

    private ResponseEntity<?> asPerson(String auth, Function<PersonKey, ResponseEntity<?>> action) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
        }
        try {
            return action.apply(person.get());
        } catch (SystemAdmins.Refused e) {
            return error(HttpStatus.FORBIDDEN, "auth.forbidden", e.getMessage());
        } catch (WebSearchSettings.Rejected | SettingRejectedException e) {
            return error(HttpStatus.BAD_REQUEST, "setting.invalidValue", e.getMessage());
        }
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
