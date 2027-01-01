package com.daquv.quvi.service.universe;

import com.daquv.quvi.service.SettingService;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.UniverseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 요청이 실어 온 좌표가 <b>호출자가 선 범위의 것인지</b>를 재는 단일 자리. 범위 축을 보는 게이트는
 * 전부 여기를 지난다 — 표면마다 복붙하면 새 표면 하나가 조용히 빠지고, 그 누락은 남의 Universe 의
 * 정의를 읽거나 지울 때에야 드러난다.
 *
 * <p><b>내용물 게이트에는 System Admin 우회가 없다.</b> {@code require*(id)} 계열은
 * {@code own.equals(target)} 한 종류뿐이고 역할을 보지 않는다. System Admin 이 남의 범위를 다루는
 * 방법은 게이트를 뛰어넘는 것이 아니라 <b>그리로 서는 것</b>이다(자기 자신을 그 범위에 배정한 뒤
 * 편집). 역할이 갈리는 자리는 범위 <i>안의 내용물</i>이 아니라 범위 <i>자체</i>의 연산이고,
 * 그것을 재는 게이트는 둘이다 — 조립·해체는 {@link #requireSystemAdmin()}, 배정과 Signup Code 발행은
 * {@link #requireAssigner(Long)}(역할에 따라 두 단계로 갈리는 유일한 자리, 자기 자신을 옮기는 배정은
 * {@link #requireAssigner(Long, String)}).
 *
 * <p>성질 넷:
 * <ul>
 *   <li><b>호출자 범위는 신원에서만 유도한다</b> — 요청이 실어 온 값을 호출자 범위로 읽지 않는다.
 *       읽는 순간 게이트는 자기가 검사할 값을 피검사자에게서 받는 것이 된다.
 *   <li><b>대상 {@code null} 은 400</b> — 403 으로 뭉개면 "안 보냈다"와 "남의 것을 보냈다"가 같은
 *       메시지가 되어, 화면 버그가 권한 문제로 보고된다.
 *   <li><b>fail-closed</b> — 대상 행이 없거나 그 행에 범위 축이 없으면 거절한다.
 *   <li><b>해체 중이면 전원 거부</b> — System Admin 도 예외가 아니다. 그래서 되짚기 계열에 조기 반환을
 *       두면 안 된다(어느 역할이든 {@link #requireUniverse} 를 끝까지 통과해야 한다).
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class UniverseScopeGuard {

    private final SettingService settingService;
    private final UniverseService universeService;
    private final UniverseRepository universeRepository;
    private final LayerVersionRepository versionRepository;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final EvalCaseRepository evalCaseRepository;
    private final EvalRunRepository evalRunRepository;
    private final EvalRunResultRepository evalRunResultRepository;

    // ── 호출자 신원 ───────────────────────────────────────────────────────────

    /**
     * 호출자가 선 범위. <b>"안 주면 전부"였던 선택 파라미터를 좁히는 자리</b>가 쓴다 — 목록 표면은
     * 이 값을 필터로 강제해서, 파라미터를 비운 요청이 전 범위를 훑지 않게 한다.
     *
     * @throws BusinessException 배정도 배포 기본 범위도 없으면 — 축 없는 호출자는 내용물에 닿지 않는다
     */
    public Long requireCallerUniverseId() {
        Long own = settingService.universeIdOf(AuthContext.getCurrentUserId());
        if (own == null) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이 작업에는 Universe 배정이 필요합니다.");
        }
        return own;
    }

    /**
     * 호출자가 선 범위를 {@link #requireUniverse} 까지 통과시켜 돌려준다 — 자기 범위를 읽는 표면이 축을
     * 세우는 자리. 함정: {@link #requireCallerUniverseId()} 만 부르면 컴파일되고 맞아 보이지만 해체 중인
     * 범위가 걸러지지 않는다.
     */
    public Long requireOwnUniverseId() {
        Long own = requireCallerUniverseId();
        requireUniverse(own);
        return own;
    }

    /**
     * 범위 <b>자체</b>의 연산(조립·해체·해체 요약)에 걸리는 역할. 범위 안의 내용물에는 걸지 않는다 —
     * 거기서 Universe Admin 과 System Admin 을 가르지 않는 것이 이 모델의 요점이다.
     */
    public void requireSystemAdmin() {
        if (!AuthContext.hasRole(QuviRole.SYSTEM_ADMIN)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "Universe 자체를 다루는 작업은 System Admin 전용입니다.");
        }
    }

    /**
     * 전 범위를 보는 사람인가 — System Admin(범위 자체의 연산)과 Access Admin(사람을 세우는 일). 범위
     * 목록과 배정이 이것으로 갈린다. 범위 <i>안의 내용물</i>에는 쓰지 않는다.
     */
    public boolean isDeploymentWide() {
        return AuthContext.isDeploymentWide();
    }

    /**
     * 이 범위로 <b>사람을 세울 수 있는가</b> — 배정과, 배정을 앞당기는 Signup Code 발행이 함께 쓴다.
     * System Admin·Access Admin 은 어느 범위로든 통과하고, Universe Admin 은 자기가 선 범위일 때만 통과한다.
     * 그 외의 역할은 어느 범위로도 통과하지 못한다.
     *
     * <p>이 클래스에서 <b>역할이 판정을 바꾸는 자리는 배정뿐</b>이다. 내용물 게이트와 달리 System Admin·Access Admin 을
     * 통과시키는 이유는 여기가 범위 <i>자체</i>의 연산이기 때문이다 — 내용물은 "그리로 서면 된다"
     * 로 우회가 대체되지만, 배정은 그 "서게 하는" 행위 자체라 대체할 우회가 없다.
     *
     * <p>함정: 호출자 범위는 배포 기본 범위까지 메우는 값이다. 기본 범위를 정한 배포에서는 Universe Admin
     * 전원이 같은 값을 풀어 서로 그 범위로 배정할 수 있는데, 그 배포는 Universe Admin 이 이미 같은 데이터
     * 경계를 공유하므로 새로 열리는 것이 없다. "배정받은 범위" 로 좁히면 반대로 기본 범위만 있는
     * Universe Admin 이 아무도 배정하지 못한다.
     *
     * @param universeId 사람을 세울 대상 범위. {@code null} 이면 400
     */
    public void requireAssigner(Long universeId) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "universeId 가 필요합니다.");
        }
        if (isDeploymentWide()) {
            return;
        }
        // 역할은 HTTP 매처에만 두지 않는다 — 확인 카드는 같은 서비스를 매처 없이 부르고, 그 문은 Semantic Layer
        // Editor 에게도 열려 있다.
        if (!AuthContext.hasRole(QuviRole.UNIVERSE_ADMIN)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "사람을 세우는 일은 그 Universe 의 Universe Admin 이나 System Admin·Access Admin 이 합니다.");
        }
        if (!universeId.equals(requireCallerUniverseId())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "자기가 선 범위로만 사람을 세울 수 있습니다.");
        }
    }

    /**
     * 배정 — {@link #requireAssigner(Long)} 에 <b>받는 사람</b>을 더한다. 자기 자신을 남의 범위로 옮기는 것
     * (갈아타기)은 System Admin 만 하고, 전 범위를 보지 않는 운영자는 지금 남의 범위에 선 사람을 데려오지 못한다.
     */
    public void requireAssigner(Long universeId, String targetUserId) {
        requireAssigner(universeId);
        // 범위 없는 사람(배정이 빈 사용자)은 아직 누구의 범위도 아니라 통과한다 — 배정이 그 자리를 채우는 일이다.
        // 배정 값 그대로 읽는다: 배포 기본 범위까지 메우면 배정 없는 사람이 전부 기본 범위 사람으로 읽힌다.
        if (!isDeploymentWide()) {
            Long current = settingService.assignedUniverseIdOf(targetUserId);
            if (current != null && !current.equals(universeId)) {
                throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                        "다른 Universe 에 선 사용자는 그 Universe 의 운영자가 옮깁니다.");
            }
        }
        // Access Admin 의 전 범위 배정은 남을 세우는 일이다 — 자기를 세우면 역할을 주는 사람이 그 범위의 고객
        // 데이터로 일하는 사람이 되어, 둘을 떼어 둔 이유가 사라진다.
        if (AuthContext.hasRole(QuviRole.SYSTEM_ADMIN) || !AuthContext.getCurrentUserId().equals(targetUserId)) {
            return;
        }
        if (!universeId.equals(requireCallerUniverseId())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "자기 자신을 다른 Universe 로 옮기는 것은 System Admin 전용입니다.");
        }
    }

    // ── 축을 직접 지목하는 표면 ────────────────────────────────────────────────

    /**
     * @param universeId 요청이 실어 온 대상 범위. {@code null} 이면 400
     */
    public void requireUniverse(Long universeId) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "universeId 가 필요합니다.");
        }
        Universe universe = universeRepository.findById(universeId)
                .orElseThrow(() -> UniverseService.notFound(universeId));
        // 소유 검사가 해체 검사보다 먼저다 — 남의 범위는 그 상태와 상관없이 남의 것으로 거절한다. 거꾸로면
        // 남의 범위 id 를 보낸 사람이 400 으로 그 범위가 해체 중인지 알아낸다.
        if (!universeId.equals(requireCallerUniverseId())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED);
        }
        // 자기 범위를 지우는 중인 사람이 그 범위를 계속 고칠 수 있으면, 이미 지나간 단계의 자리에 행이 다시 생긴다.
        if (universe.isDeleting()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "해체 중인 Universe 입니다: " + universeId);
        }
    }

    /**
     * 물리 접속을 그대로 받는 표면(introspection 등)용. <b>되짚기를 쓰지 않는다</b> — 한 DbSource 를
     * 여러 Universe 가 쓸 수 있어 "이 접속의 Universe" 에는 답이 없다. 대신 방향을 뒤집어
     * <i>내 범위가 그 접속을 묶었는가</i>를 묻는다. 답이 하나뿐이라 애매함이 없고, 같은 접속을 공유하는
     * 다른 Universe 의 존재가 판정을 흔들지 않는다.
     */
    public void requireConnection(Long dbConnectionId) {
        if (dbConnectionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "connectionId 가 필요합니다.");
        }
        Long own = requireOwnUniverseId();
        if (universeService.universeSourceIdFor(own, dbConnectionId) == null) {
            // 사유를 적는다 — 빈 "권한이 없습니다" 는 역할이 모자란 것으로 읽혀, 다른 계정으로 하라는 엉뚱한 답을 부른다.
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이 DB Source 는 지금 선 Universe 에 묶여 있지 않습니다: " + dbConnectionId);
        }
    }

    /**
     * 호출자가 선 범위가 묶은 DbSource 들 — 물리 접속 축 목록에서 "안 주면 전부"였던 파라미터를 좁히는
     * 자리용. 비어 있을 수 있다(DB Source 를 안 묶은 범위).
     */
    public List<Long> requireCallerConnectionIds() {
        return universeService.dbSourceIdsOf(requireOwnUniverseId());
    }

    // ── id 하나로 지목하는 표면 (되짚기) ───────────────────────────────────────

    public void requireVersion(Long versionId) {
        requireUniverse(universeIdOfVersion(versionId));
    }

    public void requireTable(Long versionId, Long tableId) {
        requireUniverse(universeIdOfTable(versionId, tableId));
    }

    public void requireColumn(Long versionId, Long columnId) {
        SemanticColumn element = columnRepository
                .findById(new SemanticColumn.PK(nonNull(columnId, "columnId"),
                        nonNull(versionId, "versionId")))
                .orElseThrow(() -> notFound("SemanticColumn", columnId));
        requireUniverse(universeIdOfVersion(element.getVersionId()));
    }

    public void requireExpression(Long versionId, Long expressionId) {
        SemanticExpression expression = expressionRepository
                .findById(new SemanticExpression.PK(nonNull(expressionId, "expressionId"),
                        nonNull(versionId, "versionId")))
                .orElseThrow(() -> notFound("SemanticExpression", expressionId));
        requireUniverse(universeIdOfVersion(expression.getVersionId()));
    }

    public void requireJoin(Long versionId, Long joinId) {
        SemanticJoin join = joinRepository
                .findById(new SemanticJoin.PK(nonNull(joinId, "joinId"), nonNull(versionId, "versionId")))
                .orElseThrow(() -> notFound("SemanticJoin", joinId));
        requireUniverse(universeIdOfVersion(join.getVersionId()));
    }

    /** Eval Case 의 축은 되짚지 않아도 행에 있다 — {@code quvi_eval_case.universe_id}. */
    public void requireEvalCase(Integer evalCaseId) {
        if (evalCaseId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "evalCaseId 가 필요합니다.");
        }
        EvalCase test = evalCaseRepository.findById(evalCaseId)
                .orElseThrow(() -> notFound("EvalCase", evalCaseId));
        requireUniverse(test.getUniverseId());
    }

    public void requireEvalRun(Long runId) {
        EvalRun run = evalRunRepository.findById(nonNull(runId, "runId"))
                .orElseThrow(() -> notFound("EvalRun", runId));
        requireUniverse(run.getUniverseId());
    }

    /** 결과 행에는 축이 없다 — run 을 한 번 되짚는다. */
    public void requireTestResult(Long resultId) {
        EvalRunResult result = evalRunResultRepository.findById(nonNull(resultId, "resultId"))
                .orElseThrow(() -> notFound("EvalRunResult", resultId));
        requireEvalRun(result.getRunId());
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private Long universeIdOfVersion(Long versionId) {
        LayerVersion version = versionRepository.findById(nonNull(versionId, "versionId"))
                .orElseThrow(() -> notFound("LayerVersion", versionId));
        return version.getUniverseId();
    }

    private Long universeIdOfTable(Long versionId, Long tableId) {
        SemanticTable model = tableRepository
                .findById(new SemanticTable.PK(nonNull(tableId, "tableId"), nonNull(versionId, "versionId")))
                .orElseThrow(() -> notFound("SemanticTable", tableId));
        return universeIdOfVersion(model.getVersionId());
    }

    private static Long nonNull(Long id, String name) {
        if (id == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, name + " 가 필요합니다.");
        }
        return id;
    }

    private static BusinessException notFound(String what, Object id) {
        return new BusinessException(ExceptionMessage.NOT_FOUND, what + " 를 찾을 수 없습니다: " + id);
    }
}
