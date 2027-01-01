package com.daquv.quviagent.announcement;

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

import com.daquv.quviagent.contract.AnnouncementsApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.group.GroupFeature;
import com.daquv.quviagent.group.Memberships;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 계약 {@code web-agent/announcement*} 의 면. 지금 공지와 업데이트 내역 읽기는 그것을 끈 Group 의 구성원이 아닌 로그인한 누구나(배너·설정), 목록·그룹과 쓰기는 권한
 * {@link AnnouncementPermissions#ANNOUNCEMENT_WRITE} 을 가진 사람만 한다 — 모든 사람의 화면에 뜨는 글이다. 쓰기마다 감사에 한 줄이
 * 남는다. 검증기 빈이 없는 배포에서는 모두 401 이다(닫힌 채로 실패한다).
 */
@RestController
class AnnouncementController {

    private static final String ITEMS = "/api/admin/announcements";
    private static final String GROUPS = "/api/admin/announcement-groups";

    private final ObjectProvider<IdentityVerifier> identity;
    private final Announcements announcements;
    private final AnnouncementAdmin admin;
    private final Memberships memberships;

    AnnouncementController(ObjectProvider<IdentityVerifier> identity, Announcements announcements,
                           AnnouncementAdmin admin, Memberships memberships) {
        this.identity = identity;
        this.announcements = announcements;
        this.admin = admin;
        this.memberships = memberships;
    }

    @GetMapping("/api/announcement")
    ResponseEntity<?> current(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<ResponseEntity<?>> closed = closed(auth);
        if (closed.isPresent()) {
            return closed.get();
        }
        AnnouncementsApi.Announcement now = announcements.current();
        return ResponseEntity.ok(now == null ? new AnnouncementsApi.Announcement(null, null, null, null) : now);
    }

    @GetMapping("/api/announcement/updates")
    ResponseEntity<?> updates(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<ResponseEntity<?>> closed = closed(auth);
        if (closed.isPresent()) {
            return closed.get();
        }
        return ResponseEntity.ok(new AnnouncementsApi.UpdateNoteList(announcements.updates()));
    }

    @GetMapping(ITEMS)
    ResponseEntity<?> rows(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asWriter(auth, person -> ResponseEntity.ok(new AnnouncementsApi.AnnouncementRowList(admin.rows(person.userId()))));
    }

    @PostMapping(path = ITEMS, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> create(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestBody AnnouncementsApi.AnnouncementInput body) {
        return asWriter(auth, person -> ResponseEntity.ok(admin.create(person.userId(), body)));
    }

    @PostMapping(path = ITEMS + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> update(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") long id, @RequestBody AnnouncementsApi.AnnouncementInput body) {
        return asWriter(auth, person -> ResponseEntity.ok(admin.update(person.userId(), id, body)));
    }

    @PostMapping(ITEMS + "/{id}/end")
    ResponseEntity<?> end(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                          @PathVariable("id") long id) {
        return asWriter(auth, person -> ResponseEntity.ok(admin.end(person.userId(), id)));
    }

    @PostMapping(ITEMS + "/{id}/delete")
    ResponseEntity<?> delete(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") long id) {
        return asWriter(auth, person -> {
            admin.delete(person.userId(), id);
            return ResponseEntity.noContent().build();
        });
    }

    @GetMapping(GROUPS)
    ResponseEntity<?> groups(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asWriter(auth, person ->
                ResponseEntity.ok(new AnnouncementsApi.AnnouncementGroupList(admin.groups(person.userId()))));
    }

    @PostMapping(path = GROUPS, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> createGroup(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @RequestBody AnnouncementsApi.AnnouncementGroupInput body) {
        return asWriter(auth, person -> ResponseEntity.ok(admin.createGroup(person.userId(), body)));
    }

    @PostMapping(path = GROUPS + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> updateGroup(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") long id,
                                  @RequestBody AnnouncementsApi.AnnouncementGroupInput body) {
        return asWriter(auth, person -> ResponseEntity.ok(admin.updateGroup(person.userId(), id, body)));
    }

    @PostMapping(GROUPS + "/{id}/delete")
    ResponseEntity<?> deleteGroup(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") long id) {
        return asWriter(auth, person -> {
            admin.deleteGroup(person.userId(), id);
            return ResponseEntity.noContent().build();
        });
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return error(HttpStatus.BAD_REQUEST, "request.invalid", "body is not valid JSON of the expected shape");
    }

    private interface Action {
        ResponseEntity<?> run(PersonKey person);
    }

    private ResponseEntity<?> asWriter(String auth, Action action) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            return action.run(person.get());
        } catch (AnnouncementAdmin.Refused e) {
            return error(HttpStatus.FORBIDDEN, "auth.forbidden", e.getMessage());
        } catch (Announcements.Rejected e) {
            return rejected(e);
        }
    }

    // 읽지 못하는 까닭 — 로그인하지 않았거나 그 사람의 Group 이 공지를 껐다.
    private Optional<ResponseEntity<?>> closed(String auth) {
        Optional<PersonKey> person = person(auth);
        if (person.isEmpty()) {
            return Optional.of(unauthorized());
        }
        return memberships.isOff(GroupFeature.ANNOUNCEMENTS, person.get().userId())
                ? Optional.of(error(HttpStatus.FORBIDDEN, "auth.forbidden", "announcements are turned off for this account"))
                : Optional.empty();
    }

    private Optional<PersonKey> person(String auth) {
        IdentityVerifier verifier = identity.getIfAvailable();
        return verifier == null ? Optional.empty() : verifier.verify(auth);
    }

    private static ResponseEntity<ErrorEnvelope> rejected(Announcements.Rejected e) {
        return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
