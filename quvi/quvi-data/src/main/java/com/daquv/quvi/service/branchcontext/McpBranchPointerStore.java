package com.daquv.quvi.service.branchcontext;

import com.daquv.quvi.entity.McpBranchPointer;
import com.daquv.quvi.repository.McpBranchPointerRepository;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * MCP 채널의 Branch 포인터 — 사람·Universe 마다 한 행. 쓰기·해제는 best-effort 라 실패하면 남기지 않은 것으로 본다. 읽기와 계정
 * 삭제의 정리는 실패를 던진다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpBranchPointerStore implements UserDeletionParticipant {

    private final McpBranchPointerRepository repository;

    /**
     * 없으면 null(main 이다). 읽지 못하면 던진다 — 없는 것으로 보면 연결이 말없이 main 으로 옮겨 가고, 다음 write 가 Branch 를
     * 하나 더 fork 해 포인터를 덮는다.
     */
    public Long load(String userId, Long universeId) {
        try {
            // 대소문자를 가리지 않는 collation 에서는 다른 표기의 id 행도 찾힌다 — 정확히 이 사람의 것만 쓴다.
            return repository.findByUserIdAndUniverseId(userId, universeId)
                    .filter(p -> p.getUserId().equals(userId))
                    .map(McpBranchPointer::getVersionId)
                    .orElse(null);
        } catch (RuntimeException e) {
            // tool 응답에 그대로 실리는 문장이다 — DB 오류 원문은 cause 로만 남긴다.
            throw new IllegalStateException(
                    "Could not read which Branch this MCP channel last used; retry shortly.", e);
        }
    }

    public void point(String userId, Long universeId, Long versionId) {
        try {
            if (repository.point(userId, universeId, versionId) > 0) {
                return;
            }
            try {
                repository.insert(userId, universeId, versionId);
            } catch (DataIntegrityViolationException raced) {
                // 같은 사람의 두 MCP session 이 함께 처음 Branch 를 남기면 늦은 쪽의 INSERT 가 기본키에 걸린다 — 마지막 것이 이기게 다시 쓴다.
                repository.point(userId, universeId, versionId);
            }
        } catch (RuntimeException e) {
            log.warn("MCP Branch 포인터 기록 실패 (무시): userId={}, universeId={}, {}",
                    userId, universeId, e.toString());
        }
    }

    public void clear(String userId, Long universeId) {
        try {
            repository.clear(userId, universeId);
        } catch (RuntimeException e) {
            log.warn("MCP Branch 포인터 해제 실패 (무시): userId={}, universeId={}, {}",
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
