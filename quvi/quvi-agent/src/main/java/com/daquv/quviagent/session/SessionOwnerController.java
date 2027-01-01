package com.daquv.quviagent.session;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.store.SessionMergeBlocks;
import com.daquv.quviagent.store.SessionOwners;

/**
 * 배포자가 quring 옆에 붙인 서비스가 샌드박스 컨테이너 라벨의 대화 id 로 "누가 시킨 일이고 아직 도는가"를 묻는 읽기 전용 문. 신원은
 * 배포가 정한 비밀값 하나이고(사람의 토큰이 아니다), 비밀값을 정하지 않은 배포에서는 경로가 없는 것처럼 404 다. 이 밖의 것(내용·참가자·
 * 기록)은 묻지도 답하지도 않는다.
 */
@RestController
class SessionOwnerController {

    static final String PATH = "/internal/sessions/{id}";

    private final SessionOwners owners;
    private final InternalDoorKey key;

    private final SessionMergeBlocks mergeBlocks;
    private final SandboxLeftBy leftBy;

    SessionOwnerController(SessionOwners owners, InternalDoorKey key, SessionMergeBlocks mergeBlocks, SandboxLeftBy leftBy) {
        this.owners = owners;
        this.key = key;
        this.mergeBlocks = mergeBlocks;
        this.leftBy = leftBy;
    }

    record Owner(String email) {
    }

    record Answer(boolean active, Owner owner, boolean mergeBlocked) {
    }

    @GetMapping(PATH)
    ResponseEntity<?> lookup(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                             @PathVariable("id") String id) {
        ResponseEntity<?> refusal = key.refusal(authorization);
        if (refusal != null) {
            return refusal;
        }
        var found = owners.of(id);
        if (found.isEmpty()) {
            return InternalDoorKey.refuse(HttpStatus.NOT_FOUND, "session.notFound", "no such conversation");
        }
        SessionOwners.Standing standing = found.get();
        if (standing.state() == SessionOwners.State.DELETED) {
            return InternalDoorKey.refuse(HttpStatus.GONE, "session.deleted", "the conversation was deleted");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Answer(standing.state() == SessionOwners.State.ACTIVE, new Owner(emailOf(askerOf(id, standing))),
                        mergeBlocks.isOn(id)));
    }

    // 답의 owner 는 대화를 만든 사람이 아니라 지금 도는 턴을 일으킨 사람이다. 도는 턴이 없으면 샌드박스에서 나올 수 있는 요청은 마지막 턴의
    // 사람이 백그라운드로 남긴 것뿐이라 그 사람이다 — 다른 사람의 턴은 샌드박스를 비우고 시작한다.
    private String askerOf(String id, SessionOwners.Standing standing) {
        if (standing.askerId() != null || standing.state() != SessionOwners.State.ACTIVE) {
            return standing.askerId();
        }
        return leftBy.personLeftBehind(id).orElse(null);
    }

    // 계정 키는 IdP 로 들어온 사람이면 그 로그인 이메일이다(PID-I2). 이메일 꼴이 아닌 키(비밀번호로 만든 계정)는 이메일을 모른다고 답한다.
    private static String emailOf(String ownerId) {
        return ownerId != null && ownerId.indexOf('@') > 0 ? ownerId : null;
    }
}
