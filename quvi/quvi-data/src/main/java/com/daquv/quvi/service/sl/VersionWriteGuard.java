package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchActivity;
import com.daquv.quvi.service.sl.branch.SlBranchWriters;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.MainVersionNotWritableException;
import com.daquv.quvi.repository.LayerVersionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor
public class VersionWriteGuard {

    /** 설치 흐름이 자기 첫 Universe 의 정의를 들여오는 동안만 선다 — {@link #asInstallation}. */
    private static final ThreadLocal<Boolean> INSTALLATION = new ThreadLocal<>();

    private final LayerVersionRepository layerVersionRepository;
    private final SlBranchWriters branchWriters;
    private final SlBranchActivity branchActivity;

    /**
     * 설치 흐름 안에서 일을 돌린다. 그 동안은 Semantic Layer Editor 판정을 건너뛴다 — 설치는 아직
     * 역할이 없는 사람이 <b>자기 첫 Universe</b> 를 세우는 자리이고, 그 범위에는 편집자도 승인자도 아직
     * 없다. 이 범위 밖에서 이 플래그가 서는 길은 없다.
     *
     * @param stillInstalling 고치려는 칸이 main 에서 아직 비어 있는가. 거짓이면 플래그를 세우지 않고
     *                        거절한다 — 채워진 뒤의 변경은 운영 중인 범위의 변경이라 Branch·PR 을 탄다.
     */
    public static <T> T asInstallation(BooleanSupplier stillInstalling, Supplier<T> work) {
        if (!stillInstalling.getAsBoolean()) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "설치가 끝난 범위입니다 — 이 변경은 운영자 콘솔에서 Branch 를 만들어 합니다.");
        }
        INSTALLATION.set(Boolean.TRUE);
        try {
            return work.get();
        } finally {
            INSTALLATION.remove();
        }
    }

    /**
     * 정의를 고치는 사람은 Semantic Layer Editor 여야 한다 — 화면·MCP·agent tool 이 모두 이 게이트를
     * 지나므로 여기 한 번 건다. Universe Admin 이라도 이 역할이 없으면 못 고친다.
     *
     * <p>사람이 없는 경로(기동·스케줄러)는 이 판정 밖이다 — 그 경로에는 요청이 닿지 않는다.
     */
    public static void requireEditor() {
        if (Boolean.TRUE.equals(INSTALLATION.get()) || !AuthContext.isAuthenticated()
                || AuthContext.getCurrentUserDetails() == null) {
            return;
        }
        if (!AuthContext.hasRole(QuviRole.SL_EDITOR)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "Semantic Layer 를 고치려면 Semantic Layer Editor 역할이 필요합니다.");
        }
    }

    /**
     * SL 코어용 write 게이트: 쓸 수 있는 version 은 살아 있는 Branch(main 이 아니고 ACTIVE) 하나뿐이다.
     *
     * <p>허용 목록인 이유: 막을 상태를 나열하면 새 상태가 생길 때마다 그 상태가 조용히 쓰기 가능해진다.
     * 막히는 것은 셋이다 — active main(Branch 를 파서 고친다), PR 이 열린 Branch(PR open 이 곧 freeze 라
     * 승인자가 검토한 것과 다른 것이 반영된다; 편집 재개는 PR 취소뿐이라 메시지가 그것을 지시한다),
     * 내려간 main·병합·닫힌 Branch(이력·revert·fork 의 기준이라 고정된 사본이다).
     *
     * <p>계약: 쓰는 트랜잭션 안에서, 쓰기 전에 부른다. 통과하면 그 트랜잭션이 끝날 때까지 Branch 를 쥐어 PR 열기가 편집을
     * 기다린다. 트랜잭션 밖이나 읽기 전용 트랜잭션에서는 판정만 하고 쥐지 않는다.
     *
     * <p>merge·revert·seed 는 이 게이트를 타지 않는다 — diff 적용·version copy 는 repository 직접 접근이고,
     * 대상도 Branch 가 아니라 새 main 이다.
     */
    public void rejectIfNotWritable(Long versionId) {
        rejectIfNotWritable(load(versionId));
    }

    /**
     * {@link #rejectIfNotWritable} 와 같은 판정이되 쓴 사람도 쓴 시각도 남기지 않는다.
     *
     * <p>계약: 트랜잭션 밖에서 판정부터 하고 검증 뒤에 자기 트랜잭션을 여는 편집이 먼저 부른다. 그 편집은 트랜잭션 안에서
     * {@code rejectIfNotWritable} 를 한 번 더 불러야 한다 — 그래야 시각이 커밋된 뒤에 찍힌다.
     */
    public void checkWritable(Long versionId) {
        requireWritableBranch(load(versionId));
    }

    /**
     * retrieval weight Proposal 을 반영하는 자리의 게이트 — ACTIVE main 만 통과한다.
     *
     * <p>auto-tune 은 merge 가 만든 새 main 위에서 돌고, 서버가 그 main 의 최신 Proposal 을 승인 없이 그 main 에
     * 반영한다. 살아 있는 Branch 도 거절한다: weight override 는 diff 항목이 아니라 merge 가 옛 main 의 것을 복사하므로,
     * Branch 에 반영한 값은 검토에 안 보이고 merge 에서 조용히 사라진다. 그 밖의 version 은 고정된 사본이라 쓰기 게이트와
     * 같은 거절이다.
     */
    public void rejectUnlessActiveMain(Long versionId) {
        LayerVersion version = load(versionId);
        boolean main = LayerVersion.MAIN_BRANCH_NAME.equals(version.getBranchName());
        if (main && version.getStatus() == LayerVersionStatus.ACTIVE) {
            return;
        }
        if (!main && version.getStatus() == LayerVersionStatus.ACTIVE) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "검색 가중치는 Branch 에 반영하지 않습니다 — merge 로 선 새 main 에 서버가 반영합니다.");
        }
        rejectIfNotWritable(version);
    }

    private LayerVersion load(Long versionId) {
        return layerVersionRepository.findById(versionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Version not found: " + versionId));
    }

    private void rejectIfNotWritable(LayerVersion version) {
        requireWritableBranch(version);
        // 여기를 지난 사람은 그 branch PR 의 제안자다 — 자기 변경을 자기가 승인하지 못한다.
        // 쥐기 전에 적는다 — 기록은 다른 연결을 쓰므로, 쥔 채 적으면 같은 Branch 를 기다리는 편집들이 연결을 다 쥔 순간 서로 멈춘다.
        branchWriters.recordCurrentWriter(version);
        holdWhileWriting(version.getVersionId());
        branchActivity.touch(version);
    }

    // 위의 판정은 잠그지 않은 읽기다 — 그사이 PR 이 열렸으면 여기서 멈춰야 편집이 얼린 Branch 에 커밋되지 않는다.
    private void holdWhileWriting(Long versionId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            return;
        }
        if (layerVersionRepository.lockIfActive(versionId).isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그사이 PR 이 열렸거나 Branch 가 닫혔습니다 — 화면을 새로고침해 주세요.");
        }
    }

    private void requireWritableBranch(LayerVersion version) {
        boolean main = LayerVersion.MAIN_BRANCH_NAME.equals(version.getBranchName());
        if (!main && version.getStatus() == LayerVersionStatus.ACTIVE) {
            requireEditor();
            return;
        }
        if (main && version.getStatus() == LayerVersionStatus.ACTIVE) {
            // 화면이 이 좌표로 Branch 를 파고 같은 쓰기를 다시 보낸다 — 거절이 곧 "Branch 가 필요하다" 는 신호다.
            throw new MainVersionNotWritableException(version.getUniverseId(), version.getVersionId());
        }
        throw new BusinessException(refusalFor(version.getStatus()));
    }

    private static ExceptionMessage refusalFor(LayerVersionStatus status) {
        if (status == LayerVersionStatus.PR_OPEN) {
            return ExceptionMessage.PR_OPEN_VERSION_NOT_WRITABLE;
        }
        return ExceptionMessage.CLOSED_VERSION_NOT_WRITABLE;
    }
}
