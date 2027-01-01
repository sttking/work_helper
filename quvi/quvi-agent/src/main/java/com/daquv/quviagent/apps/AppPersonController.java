package com.daquv.quviagent.apps;

import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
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
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.AppsApi.AppFolders;
import com.daquv.quviagent.contract.AppsApi.AppFoldersInput;
import com.daquv.quviagent.contract.AppsApi.AppHideInput;
import com.daquv.quviagent.contract.AppsApi.AppMark;
import com.daquv.quviagent.contract.AppsApi.AppPerson;
import com.daquv.quviagent.contract.AppsApi.AppPinInput;
import com.daquv.quviagent.contract.AppsApi.AppPinOrder;
import com.daquv.quviagent.contract.AppsApi.AppPinOrderInput;
import com.daquv.quviagent.contract.AppsApi.AppPinned;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.settings.UserSettingService;

/**
 * 계약 {@code web-agent/app-person} 의 면 — 호출한 사람 자신의 핀·연 때·숨김·폴더·별표와 고른 앱을 읽고, 핀·숨김·폴더를 바꾼다. 남의 것을 읽거나
 * 바꾸는 길은 없다. 신원 검증기 빈이 없는 배포에서는 모두 401 이다.
 */
@RestController
class AppPersonController {

    private final ObjectProvider<IdentityVerifier> identity;
    private final AppMarks marks;
    private final AppAdmin admin;
    private final AppStars stars;
    private final AppStore store;
    private final AppPicks picks;
    private final UserSettingService settings;

    AppPersonController(ObjectProvider<IdentityVerifier> identity, AppMarks marks, AppAdmin admin, AppStars stars,
                        AppStore store, AppPicks picks, UserSettingService settings) {
        this.identity = identity;
        this.marks = marks;
        this.admin = admin;
        this.stars = stars;
        this.store = store;
        this.picks = picks;
        this.settings = settings;
    }

    @GetMapping("/api/app-person")
    ResponseEntity<?> read(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        String starred = stars.of(person.get()).orElse(null);
        List<AppMark> kept = marks.of(person.get()).stream()
                .map(m -> new AppMark(m.getAppId(), m.isPinned(), AppTimes.millis(m.getLastOpenedAt()),
                        m.isHidden(), m.getPinOrder())).toList();
        List<String> listed = store.shownTo(person.get()).stream().map(shown -> shown.app().id()).toList();
        List<String> picked = picks.shownTo(person.get().userId(), listed).stream()
                .map(p -> p.pick().alias()).toList();
        return ResponseEntity.ok(new AppPerson(person.get().userId(), starred, kept, picked,
                marks.foldersOf(person.get()), recentApps(person.get())));
    }

    @PostMapping(path = "/api/app-pins", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> pin(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                          @RequestBody AppPinInput body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            return ResponseEntity.ok(new AppPinned(body.appId(), true,
                    AppTimes.millis(admin.pin(person.get().userId(), body.appId()))));
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    @PostMapping(path = "/api/app-pins/delete", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> unpin(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @RequestBody AppPinInput body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            admin.unpin(person.get().userId(), body.appId());
            return ResponseEntity.noContent().build();
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    @PostMapping(path = "/api/app-pins/order", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> order(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @RequestBody AppPinOrderInput body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            return ResponseEntity.ok(new AppPinOrder(admin.orderPins(person.get().userId(), body.appIds())));
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    @PostMapping(path = "/api/app-hides", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> hide(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestBody AppHideInput body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            admin.hide(person.get().userId(), body.appId());
            return ResponseEntity.noContent().build();
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    @PostMapping(path = "/api/app-hides/delete", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> unhide(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestBody AppHideInput body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            admin.unhide(person.get().userId(), body.appId());
            return ResponseEntity.noContent().build();
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    @PostMapping(path = "/api/app-folders", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> folders(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @RequestBody AppFoldersInput body) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            return ResponseEntity.ok(new AppFolders(
                    admin.replaceFolders(person.get().userId(), body.folders())));
        } catch (AppAdmin.Refused e) {
            return refused(e);
        }
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return invalid("body is not valid JSON of the expected shape");
    }

    private Integer recentApps(PersonKey person) {
        String chosen = settings.chosen(person).get(UserSettingService.RECENT_APPS);
        return chosen == null ? null : Integer.valueOf(chosen);
    }

    private Optional<PersonKey> person(String auth) {
        IdentityVerifier verifier = identity.getIfAvailable();
        return verifier == null ? Optional.empty() : verifier.verify(auth);
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON).body(envelope("auth.required", "identity token required"));
    }

    private static ResponseEntity<ErrorEnvelope> invalid(String message) {
        return error(HttpStatus.BAD_REQUEST, "app.invalidValue", message);
    }

    private static ResponseEntity<ErrorEnvelope> refused(AppAdmin.Refused e) {
        return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(envelope(code, message));
    }

    private static ErrorEnvelope envelope(String code, String message) {
        return new ErrorEnvelope(code, message, null, null);
    }
}
