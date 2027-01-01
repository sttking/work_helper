package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.service.sl.LayerVersionTextLimits;
import com.daquv.quvi.service.sl.SlVersionDataCopyService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.service.sql.mask.SensitiveAtRestKeyGuard;
import com.daquv.quvi.util.UniqueViolation;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

/**
 * SL domain 의 branch / version 생성·종료 라이프사이클. merge / PR / delete는 다른 sub-service.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlBranchService {

    private static final List<LayerVersionStatus> LIVE_BRANCH_STATUSES =
            List.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN);

    private final LayerVersionRepository versionRepository;
    private final PrSelectedEntryRepository prSelectedEntryRepository;
    private final SlVersionDataCopyService dataCopyService;
    private final SlVersionQueryService queryService;
    private final SensitiveAtRestKeyGuard atRestKeyGuard;
    private final SlReviewService reviewService;
    private final ApplicationEventPublisher eventPublisher;

    @PersistenceContext
    private EntityManager entityManager;

    // ===== 첫 main 커밋 =====

    @Transactional
    public LayerVersion createVersionForUniverse(Long universeId, String message) {
        // 이 길은 첫 main 전용이다 — ACTIVE main 이 둘이 되면 그 Universe 의 main 조회가 전부 실패한다.
        if (queryService.findMainVersion(universeId).isPresent()) {
            throw new BusinessException(ExceptionMessage.DUPLICATE_RESOURCE,
                    "이 Universe 에는 이미 main 이 있습니다 — main 은 PR merge 로만 바뀝니다.");
        }
        Integer maxVersion = versionRepository.findMaxVersionByUniverseIdAndBranchName(
                universeId, MAIN_BRANCH_NAME);
        int nextVersion = maxVersion + 1;

        LayerVersion newVersion = versionRepository.save(LayerVersion.builder()
                .universeId(universeId)
                .version(nextVersion)
                .message(message)
                .branchName(MAIN_BRANCH_NAME)
                .status(LayerVersionStatus.ACTIVE)
                .createdBy("system")
                .build());

        Long copyFromId = null;
        if (maxVersion > 0) {
            // 마지막 main 커밋에서 잇는다 — main 만 고른다. 번호는 (Universe, branch) 마다 따로 늘어
            // Universe 전체에서 가장 큰 번호는 branch·닫힌 branch·snapshot 일 수 있다(SV-I8 이 금하는 대체).
            Long newId = newVersion.getVersionId();
            LayerVersion previous = versionRepository
                    .findByUniverseIdAndBranchNameOrderByVersionDesc(universeId, MAIN_BRANCH_NAME)
                    .stream()
                    .filter(v -> !v.getVersionId().equals(newId))
                    .findFirst()
                    .orElse(null);
            copyFromId = (previous != null) ? previous.getVersionId() : null;
        }

        if (copyFromId != null) {
            // 원본이 닫힌 version 이면 키가 있던 시절의 Hide from everyone 을 들고 있을 수 있다.
            atRestKeyGuard.rejectIfRaised(copyFromId, Set.of());
            dataCopyService.copyVersionData(copyFromId, newVersion.getVersionId());
            dataCopyService.copyContextToVersion(copyFromId, newVersion.getVersionId());
        }

        log.info("SL version created: universeId={}, version={}, versionId={}",
                universeId, nextVersion, newVersion.getVersionId());
        eventPublisher.publishEvent(new MainVersionCreated(universeId, newVersion.getVersionId()));
        return newVersion;
    }

    /**
     * 운영 중인 main 을 한 칸 전진시킨다 — 현재 main 의 데이터를 통째로 물려받은 새 ACTIVE main 을
     * 만들고 옛 main 을 MERGED 로 내린다. 호출자는 반환된 version 에 자기 변경을 쓴다.
     *
     * <p><b>왜 "고치고 커밋" 이 아니라 "커밋하고 고치기" 인가</b>: 살아 있는 versionId 의 데이터는
     * immutable snapshot 이라 운영 중인 main 행을 직접 고칠 수 없다. 바꾸려면 새 커밋을
     * 만드는 것이 유일한 표현이다.
     *
     * <p>옛 main 을 내리는 조건부 UPDATE 가 0 행이면 <b>중단한다</b> — 그사이 다른 advance 가 반영된
     * 것이고, 이 트랜잭션의 복사는 옛 main 기준으로 끝난 상태다.
     */
    @Transactional
    public LayerVersion advanceMain(Long universeId, String message, String createdBy) {
        LayerVersion currentMain = queryService.getMainVersion(universeId);
        Integer maxVersion = versionRepository.findMaxVersionByUniverseIdAndBranchName(
                universeId, MAIN_BRANCH_NAME);

        LayerVersion newMain = versionRepository.save(LayerVersion.builder()
                .universeId(universeId)
                .version(maxVersion + 1)
                .message(message)
                .branchName(MAIN_BRANCH_NAME)
                .sourceVersionId(currentMain.getVersionId())
                .status(LayerVersionStatus.ACTIVE)
                .createdBy(createdBy)
                .build());

        dataCopyService.copyVersionData(currentMain.getVersionId(), newMain.getVersionId());
        dataCopyService.copyContextToVersion(currentMain.getVersionId(), newMain.getVersionId());

        // 조건부 UPDATE 가 영속성 컨텍스트를 우회하므로 옛 main 의 managed 사본을 먼저 치운다.
        entityManager.flush();
        entityManager.clear();
        if (versionRepository.retireActiveMain(currentMain.getVersionId()) == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그사이 다른 변경이 main 에 반영되었습니다. 다시 시도해주세요.");
        }

        log.info("Main advanced: universeId={}, {} -> {}",
                universeId, currentMain.getVersionId(), newMain.getVersionId());
        return newMain;
    }

    // ===== Branch CRUD =====

    /** 호출자가 이미 Universe 를 들고 있는 자리용 — DbSource 로 내렸다 되돌리는 왕복을 막는다. */
    @Transactional
    public LayerVersion createBranchForUniverse(Long universeId, String branchName,
                                      String message, String createdBy, Long sourceVersionId) {
        String name = normalizeBranchName(branchName);
        validateBranchName(name);
        validateBranchMessage(message);
        Integer maxVersion = versionRepository.findMaxVersionByUniverseIdAndBranchName(universeId, name);
        requireNewNameUnused(universeId, name, null);

        // sourceVersionId 지정 시 해당 커밋에서, 아니면 현재 main에서 분기
        Long copyFromId;
        if (sourceVersionId != null) {
            copyFromId = sourceInUniverse(universeId, sourceVersionId);
            // 지난 커밋은 키가 있던 시절의 Hide from everyone 을 들고 있을 수 있다 — main 이 이미 든 것만 받는다.
            atRestKeyGuard.rejectIfRaised(copyFromId, atRestKeyGuard.hiddenFromEveryone(
                    queryService.findMainVersion(universeId).map(LayerVersion::getVersionId).orElse(null)));
        } else {
            copyFromId = queryService.getMainVersion(universeId).getVersionId();
        }

        LayerVersion branch;
        try {
            branch = versionRepository.saveAndFlush(LayerVersion.builder()
                    .universeId(universeId)
                    .version(maxVersion + 1)
                    .message(message)
                    .branchName(name)
                    .sourceVersionId(copyFromId)
                    .status(LayerVersionStatus.ACTIVE)
                    .createdBy(createdBy)
                    .build());
        } catch (DataIntegrityViolationException e) {
            if (UniqueViolation.isOn(e, LayerVersion.NUMBER_CONSTRAINT)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, nameTaken(name), e);
            }
            throw e;
        }

        dataCopyService.copyVersionData(copyFromId, branch.getVersionId());
        // context 네 종은 SL 핵심과 저장 형태가 달라(본문이 text_store, 규칙은 소유 축) 별도 복사다.
        dataCopyService.copyContextToVersion(copyFromId, branch.getVersionId());

        log.info("Branch created: universeId={}, branch={}, versionId={}, sourceVersionId={}",
                universeId, name, branch.getVersionId(), copyFromId);
        return branch;
    }

    /**
     * PR 이 열린 branch 를 거부하는 이유: freeze 중 편집 경로를 이름에만 열어두면 승인자가
     * 목록에서 본 Branch 와 반영되는 Branch 가 이름으로 갈려 무엇을 승인하는지 지목할 근거가 사라진다.
     */
    @Transactional
    public LayerVersion updateBranch(Long branchVersionId, String branchName, String message) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        // 여기만 대소문자를 구분한다(입력 검사는 구분하지 않는다): 이 규칙이 생기기 전에 만들어진
        // "MAIN" 류 이름의 Branch 가 남아 있다면 그건 고칠 수 있어야 한다. 이 자리를 ignore-case 로
        // 넓히면 그 Branch 는 rename 도 close 도 막혀 영영 못 치운다.
        if (MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "main Branch 는 수정할 수 없습니다.");
        }
        if (!LayerVersionStatus.ACTIVE.equals(branch.getStatus())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "활성 상태의 Branch 만 수정할 수 있습니다. PR 이 열려 있다면 PR 을 취소한 뒤 수정하세요.");
        }

        String newName = normalizeBranchName(branchName);
        validateBranchName(newName);
        validateBranchMessage(message);

        String previousName = branch.getBranchName();
        // 번호는 이름별로 센다 — 닫히거나 병합된 같은 이름의 행이 같은 번호를 들고 있을 수 있어, 이름이 바뀌면 새 이름의 다음 번호로 옮긴다.
        // 번호를 가리키는 곳은 없다(포인터는 versionId).
        Integer version = previousName.equals(newName) ? branch.getVersion()
                : versionRepository.findMaxVersionByUniverseIdAndBranchName(branch.getUniverseId(), newName) + 1;
        // 이름을 그대로 둔 수정은 대소문자만 다른 옛 짝이 있어도 막지 않는다 — 막으면 그 둘은 설명도 고칠 수 없다.
        if (previousName.equals(newName)) {
            requireNameUnused(branch.getUniverseId(), newName, branchVersionId);
        } else {
            requireNewNameUnused(branch.getUniverseId(), newName, branchVersionId);
        }
        // 위의 ACTIVE 판정은 잠그지 않은 읽기다 — 그사이 PR 이 열렸으면 여기서 멈춰야 얼린 branch 가 편집할 수 있는 branch 로 덮이지 않는다.
        if (versionRepository.editBranchInfoIfActive(branchVersionId, newName, version, message) == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그사이 PR 이 열렸거나 Branch 가 닫혔습니다 — 화면을 새로고침해 주세요.");
        }

        log.info("Branch updated: versionId={}, branch={} -> {}", branchVersionId, previousName, newName);
        return versionRepository.findById(branchVersionId).orElseThrow();
    }

    @Transactional
    public void closeBranch(Long branchVersionId, String closedBy) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        if (MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "main Branch 는 닫을 수 없습니다.");
        }
        if (!LayerVersionStatus.ACTIVE.equals(branch.getStatus())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "활성 상태의 Branch 만 닫을 수 있습니다.");
        }

        // 위의 ACTIVE 판정은 잠그지 않은 읽기다 — 그사이 PR 이 열렸으면 여기서 멈춰야 열린 PR 이 decline 없이 닫힌 branch 로 덮이지 않는다.
        if (versionRepository.closeIfActive(branchVersionId, LocalDateTime.now(), closedBy) == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그사이 PR 이 열렸거나 Branch 가 닫혔습니다 — 화면을 새로고침해 주세요.");
        }
        log.info("Branch closed: versionId={}, branch={}", branchVersionId, branch.getBranchName());
    }

    /**
     * 닫힌 branch 를 다시 연다. 닫을 때 정의 data 는 지우지 않으므로(상태만 바뀐다) 열면 닫기 전 그대로 이어진다.
     *
     * <p>기준 version 이 이미 지워졌으면 열지 않는다 — 그 branch 는 merge·rebase 가 거절되는 자리라, 열어 봐야 편집만
     * 쌓이고 반영할 길이 없다. 병합된 branch 는 이 경로 밖이다(닫힌 것만 연다).
     */
    @Transactional
    public LayerVersion reopenBranch(Long branchVersionId) {
        reviewService.requireProposerToReopen(branchVersionId);
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        if (MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "main Branch 는 다시 열 수 없습니다.");
        }
        if (!LayerVersionStatus.CLOSED.equals(branch.getStatus())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "닫힌 Branch 만 다시 열 수 있습니다.");
        }
        if (branch.getSourceVersionId() == null || !versionRepository.existsById(branch.getSourceVersionId())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "갈라져 나온 기준 version 이 지워져 다시 열 수 없습니다. 현재 main 에서 새 Branch 를 만들어 옮기세요.");
        }
        // 닫을 때의 (더 낮은) 번호를 그대로 들고 열면 그사이 같은 이름으로 살아난 branch 와 번호가 갈려 고유성이 잡지 못한다 —
        // 열 때도 그 이름의 다음 번호로 옮긴다.
        Integer version = versionRepository.findMaxVersionByUniverseIdAndBranchName(
                branch.getUniverseId(), branch.getBranchName()) + 1;
        requireNameUnused(branch.getUniverseId(), branch.getBranchName(), branchVersionId);
        // 닫힌 Branch 는 키가 있던 시절의 Hide from everyone 을 들고 있을 수 있다 — 열면 다시 실행될 수 있는 version 이 된다.
        atRestKeyGuard.rejectIfRaised(branchVersionId, Set.of());

        // 조건을 DB 에 맡긴다 — 읽고 나서 그사이 다른 요청이 이 branch 를 열거나 PR 을 열었다면 0 이다.
        // 닫힌 PR 의 선택 집합은 닫힌 동안의 기록이다 — 다시 열면 취소처럼 버리고, PR 은 새로 골라 연다. 아래 갱신보다
        // 먼저 둔다: 갱신이 이 삭제를 flush 하고, 그 뒤의 clear 는 flush 되지 않은 삭제를 버린다.
        prSelectedEntryRepository.deleteByVersionId(branchVersionId);
        if (versionRepository.reopenClosed(branchVersionId, version, LocalDateTime.now()) == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "닫힌 Branch 만 다시 열 수 있습니다.");
        }
        entityManager.clear();
        log.info("Branch reopened: versionId={}, branch={}", branchVersionId, branch.getBranchName());
        return versionRepository.findById(branchVersionId).orElseThrow();
    }

    // ===== 이름·설명 규칙 (생성·수정 공용) =====

    /**
     * 검사·중복 판정·저장이 전부 이 결과를 쓴다 — 한 곳이라도 원문을 쓰면 {@code " x"} 와 {@code "x"}
     * 가 서로 다른 이름으로 통과해 활성 branch 이름이 겹친다.
     */
    private String normalizeBranchName(String branchName) {
        return (branchName == null) ? null : branchName.trim();
    }

    private void validateBranchName(String branchName) {
        if (branchName == null || branchName.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Branch 이름을 입력해주세요.");
        }
        // ignore-case 인 이유: quvibot 의 branch 판정이 `equalsIgnoreCase(MAIN_BRANCH_NAME)` 다
        // (BranchContextService). "MAIN" 을 통과시키면 그 branch 는 session 이 main 으로 취급해
        // 매 턴 새로 fork 뜨고 branch 목록에서도 사라진다.
        if (MAIN_BRANCH_NAME.equalsIgnoreCase(branchName)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'main'은 Branch 이름으로 사용할 수 없습니다.");
        }
        LayerVersionTextLimits.requireWithinBytes(
                branchName, LayerVersionTextLimits.BRANCH_NAME_MAX_BYTES, "Branch 이름");
    }

    private void validateBranchMessage(String message) {
        LayerVersionTextLimits.requireWithinBytes(
                message, LayerVersionTextLimits.MESSAGE_MAX_BYTES, "변경 내용");
    }

    /**
     * {@code branchName} 이 열린 Branch 의 것이 아니면 그대로, 겹치면 {@code -2}, {@code -3} … 을 붙인 첫 빈 이름. 사람이 없는 run 이
     * 같은 이름을 다시 지어도 거절되지 않게 하는 자리다. 고른 뒤 만들기 전에 다른 run 이 같은 이름을 가져가면 만들기가 거절된다.
     */
    @Transactional(readOnly = true)
    public String unusedBranchName(Long universeId, String branchName) {
        String base = normalizeBranchName(branchName);
        String name = base;
        for (int n = 2; liveBranchNamed(universeId, name, null).isPresent(); n++) {
            name = base + "-" + n;
        }
        return name;
    }

    /**
     * 살아 있는 branch 는 편집 가능(ACTIVE)과 PR 이 열려 얼린(PR_OPEN) 것 둘이다 — PR_OPEN 을 빼면 그 PR 을 취소할 때
     * 같은 이름의 ACTIVE 가 둘이 되어 단건 조회가 터진다. 목록으로 읽는 이유는 이미 겹친 행이 있어도 이 검사가
     * 터지지 않고 거절하게 하려는 것이다.
     *
     * <p>호출 순서: 이 검사는 잠그지 않은 읽기라, 이름을 새로 살리는 쓰기(fork·rename·reopen)는 그 이름의 다음 번호를 이 검사보다
     * <b>먼저</b> 읽어 그 번호로 쓴다. 그러면 검사 뒤에 같은 이름이 살아난 경우는 같은 번호를 골라 (Universe, 이름, 번호)
     * 고유성에 걸리고, 번호를 읽은 뒤 검사 전에 살아난 경우는 이 검사가 본다. 순서를 바꾸면 검사와 번호 읽기 사이에 살아난 것이
     * 어느 쪽에도 걸리지 않는다.
     *
     * @param selfVersionId 이름을 바꾸는 자기 자신 — 자기 이름과의 충돌은 무시한다. 생성이면 null.
     */
    private void requireNameUnused(Long universeId, String branchName, Long selfVersionId) {
        boolean taken = versionRepository.findByUniverseIdAndBranchNameAndStatusIn(
                        universeId, branchName, LIVE_BRANCH_STATUSES)
                .stream()
                .anyMatch(v -> !v.getVersionId().equals(selfVersionId));
        if (taken) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, nameTaken(branchName));
        }
    }

    /**
     * 이름을 새로 붙이는 쓰기(생성·이름이 바뀌는 수정)의 검사 — 대소문자만 다른 이름도 같은 이름이다. 호출 순서는
     * {@link #requireNameUnused} 와 같다. 다만 고유성은 쓴 그대로의 이름을 세므로, 대소문자만 다른 두 이름을 동시에 만들면 둘 다
     * 살아난다 — 이미 그런 짝이 있을 때처럼 이름으로 부르는 자리가 둘을 가른다.
     */
    private void requireNewNameUnused(Long universeId, String branchName, Long selfVersionId) {
        liveBranchNamed(universeId, branchName, selfVersionId).ifPresent(v -> {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, nameTaken(v.getBranchName()));
        });
    }

    // 비교를 DB 에 맡기지 않는다 — 대소문자를 접는 규칙이 DBMS·collation 마다 다르다.
    private Optional<LayerVersion> liveBranchNamed(Long universeId, String branchName, Long selfVersionId) {
        return versionRepository.findByUniverseIdAndBranchNameNotAndStatusInOrderByCreatedAtDesc(
                        universeId, MAIN_BRANCH_NAME, LIVE_BRANCH_STATUSES)
                .stream()
                .filter(v -> !v.getVersionId().equals(selfVersionId))
                .filter(v -> branchName.equalsIgnoreCase(v.getBranchName()))
                .findFirst();
    }

    private static String nameTaken(String branchName) {
        return "이미 활성 상태인 Branch 가 존재합니다: " + branchName;
    }

    // 다른 Universe 의 version 을 복사의 원천으로 받지 않는다 — 받으면 그 Universe 의 Semantic Layer·context 가 이 Universe 의
    // Branch 로 넘어온다. 있다는 사실도 드러내지 않게 없는 것과 같은 NOT_FOUND 로 거절한다.
    private Long sourceInUniverse(Long universeId, Long sourceVersionId) {
        LayerVersion source = versionRepository.findById(sourceVersionId)
                .filter(v -> universeId.equals(v.getUniverseId()))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Source version not found: " + sourceVersionId));
        // Branch 에서 갈라지면 그 Branch 가 merge 될 때 정의 데이터가 지워져, 이 Branch 의 merge·rebase·충돌 검사가 빈 기준과
        // diff 해 삭제를 잃은 채 성공한다. Eval Run 의 복사본은 갈라진 Branch 가 살아 있는 동안 정리되지 않으므로 받는다.
        if (!MAIN_BRANCH_NAME.equals(source.getBranchName()) && source.getStatus() != LayerVersionStatus.SNAPSHOT) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Branch 는 main 커밋에서만 만들 수 있습니다 — 다른 Branch(" + source.getBranchName() + ")에서는 갈라질 수 없습니다.");
        }
        return source.getVersionId();
    }
}
