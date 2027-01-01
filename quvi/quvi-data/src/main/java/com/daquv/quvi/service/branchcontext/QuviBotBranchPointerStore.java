package com.daquv.quvi.service.branchcontext;

import com.daquv.quvi.entity.QuviBotBranchPointer;
import com.daquv.quvi.repository.QuviBotBranchPointerRepository;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 콘솔 agent 채널의 Branch 포인터 — 사람·Universe 마다 한 행. 읽기·쓰기·해제는 best-effort 라 실패하면 남기지 않은 것·없는 것으로
 * 본다(포인터가 없으면 main 이다). 계정 삭제의 정리만 실패를 던진다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuviBotBranchPointerStore implements UserDeletionParticipant {

    private final QuviBotBranchPointerRepository repository;

    public Optional<QuviBotBranchPointer> load(String userId, Long universeId) {
        try {
            // 대소문자를 가리지 않는 collation 에서는 다른 표기의 id 행도 찾힌다 — 정확히 이 사람의 것만 쓴다.
            return repository.findByUserIdAndUniverseId(userId, universeId)
                    .filter(p -> p.getUserId().equals(userId));
        } catch (RuntimeException e) {
            log.warn("agent Branch 포인터 읽기 실패 (main 취급): userId={}, universeId={}, {}",
                    userId, universeId, e.toString());
            return Optional.empty();
        }
    }

    /** 가리키는 Branch 와 마지막 활동 시각을 함께 쓴다 — 같은 Branch 면 시각만 밀리는 셈이다. */
    public void point(String userId, Long universeId, Long versionId, LocalDateTime touchedAt) {
        try {
            if (repository.point(userId, universeId, versionId, touchedAt) > 0) {
                return;
            }
            try {
                repository.insert(userId, universeId, versionId, touchedAt);
            } catch (DataIntegrityViolationException raced) {
                // 같은 사람의 두 탭이 함께 처음 고르면 늦은 쪽의 INSERT 가 기본키에 걸린다 — 마지막 선택이 이기게 다시 쓴다.
                repository.point(userId, universeId, versionId, touchedAt);
            }
        } catch (RuntimeException e) {
            log.warn("agent Branch 포인터 기록 실패 (무시): userId={}, universeId={}, {}",
                    userId, universeId, e.toString());
        }
    }

    public void clear(String userId, Long universeId) {
        try {
            repository.clear(userId, universeId);
        } catch (RuntimeException e) {
            log.warn("agent Branch 포인터 해제 실패 (무시): userId={}, universeId={}, {}",
                    userId, universeId, e.toString());
        }
    }

    // 같은 id 의 새 계정이 옛 계정의 Branch 를 이어받지 않게.
    @Override
    public void purgeForUserDeletion(String userId) {
        repository.findByUserId(userId).stream()
                .filter(p -> p.getUserId().equals(userId))
                .forEach(p -> repository.clear(p.getUserId(), p.getUniverseId()));
    }
}
