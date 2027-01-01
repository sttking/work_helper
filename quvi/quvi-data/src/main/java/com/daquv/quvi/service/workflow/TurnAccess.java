package com.daquv.quvi.service.workflow;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

/**
 * 한 turn 을 볼 수 있는 사람 — turn 을 열거나 가리키는 모든 자리가 이 하나로 판정한다. 자리마다 따로 풀면 한 자리에서 막힌
 * 남의 turn 이 다른 자리로 열린다. 본인의 turn 이거나, System Admin 이거나, 남의 turn 을 읽는 역할이 그 turn 이 답한
 * Universe 에 서 있을 때다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TurnAccess {

    /** 자기 것이 아닌 발화를 읽는 역할 — 펼친 역할로 잰다. */
    public static final Set<QuviRole> OTHERS_READERS = QuviRole.CURATION_READERS;

    private final SettingService settingService;
    private final TurnUniverseResolver turnUniverseResolver;
    private final WorkflowRepository workflowRepository;

    // 남의 발화를 보는 사람 — Universe Admin 이 하는 일을 System Admin 도 한다. Semantic Layer 역할은 무엇을 고칠지 그 발화에서
    // 찾고, Auditor 는 기록을 읽는다. 볼 수 있는가일 뿐 Masking 의 운영자가 아니다 — 무엇을 가릴지는 MaskingViewer 가 정한다.
    public static boolean readsOthers(Set<QuviRole> roles) {
        return roles.stream().anyMatch(OTHERS_READERS::contains);
    }

    // System Admin 은 모든 Universe 의 발화를 한 자리에서 검토한다 — Universe 를 하나씩 옮겨 다니며 보지 않는다.
    public static boolean readsEveryUniverse(Set<QuviRole> roles) {
        return roles != null && roles.contains(QuviRole.SYSTEM_ADMIN);
    }

    public boolean canSee(Workflow turn, String viewerId, Set<QuviRole> roles) {
        return readsEveryUniverse(roles)
                || readsInSameUniverse(turn, viewerId, roles)
                || (turn.getUserId() != null && turn.getUserId().equals(viewerId));
    }

    // 대상의 Universe 는 남의 발화를 읽는 역할일 때만 푼다 — 옛 발화는 session·사용자 행을 더 읽어야 풀린다.
    // 같은 회사여도 다른 소스를 보면 남의 발화다 — System Admin 이 아니면 경계는 Universe 다.
    private boolean readsInSameUniverse(Workflow turn, String viewerId, Set<QuviRole> roles) {
        if (!readsOthers(roles)) {
            return false;
        }
        return readersIn(settingService.universeIdOf(viewerId), turn);
    }

    /**
     * 그 Universe 에서 남의 turn 을 읽는 역할의 사람이 모두 볼 수 있는가 — 한 사람이 아니라 그 Universe 의 읽는 사람 모두에게 보이는
     * 자리(Issue 의 연결)가 가리켜도 되는지를 묻는다. 본인의 turn 이어도 다른 Universe 에서 답했으면 아니다.
     */
    public boolean readersIn(Long universeId, Workflow turn) {
        return universeId != null && universeId.equals(turnUniverseResolver.universeOf(turn));
    }

    public void requireVisible(Workflow turn, String viewerId, Set<QuviRole> roles) {
        if (!canSee(turn, viewerId, roles)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
    }

    /** 없는 turn 도 남의 turn 과 같이 거절한다 — 갈라 주면 workflowId 가 있는지 드러난다. */
    public void requireVisible(String workflowId, String viewerId, Set<QuviRole> roles) {
        requireVisible(workflowRepository.findByWorkflowId(workflowId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_AUTHORIZED)), viewerId, roles);
    }
}
