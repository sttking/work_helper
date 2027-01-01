package com.daquv.quvi.service.universe;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.GuardrailEventRepository;
import com.daquv.quvi.repository.InquiryPurposeChoiceRepository;
import com.daquv.quvi.repository.InquiryPurposeInquiryRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.SessionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.checkpoint.VersionState;
import com.daquv.quvi.service.universe.teardown.ColumnLabelTeardown;
import com.daquv.quvi.service.universe.teardown.ColumnProfileTeardown;
import com.daquv.quvi.service.universe.teardown.DecisionTrainingTeardown;
import com.daquv.quvi.service.universe.teardown.DecodingRuleTeardown;
import com.daquv.quvi.service.universe.teardown.DocumentTeardown;
import com.daquv.quvi.service.universe.teardown.IssueTeardown;
import com.daquv.quvi.service.universe.teardown.SavedArtifactTeardown;
import com.daquv.quvi.service.universe.teardown.SemanticLayerTeardown;
import com.daquv.quvi.service.universe.teardown.SuggestionTeardown;
import com.daquv.quvi.service.universe.teardown.EvalTeardown;
import com.daquv.quvi.service.universe.teardown.UniverseConfigTeardown;
import com.daquv.quvi.service.universe.teardown.UniverseTeardownStep;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * 범위 해체 — Universe 하나와 그 안에 쌓인 것을 지운다.
 *
 * <p><b>한 트랜잭션에 담지 않는다.</b> 담으면 어느 한 단계가 실패할 때마다 전부 되돌아가므로, 같은
 * 이유로 매번 실패하는 범위는 영영 못 지운다. 대신 단계마다 커밋하고 각 단계를 멱등으로 만들어,
 * 끊긴 해체는 다시 부르면 <b>이어서</b> 지운다.
 *
 * <p><b>사람이 서 있는 범위는 지우지 않는다</b> — 배정된 사용자가 하나라도 있으면 거부하고 그 목록을
 * 돌려준다. 여기서 배정을 대신 풀어 주지 않는 것이 요점이다: 풀면 그 사람들은 다음 로그인부터 다른
 * 데이터를 보게 되는데, 아무도 그렇게 하기로 결정한 적이 없고 화면상으로는 그냥 "데이터가 달라졌다"
 * 라서 관측되지 않는다. 옮길지 말지는 운영자의 결정이므로 이름을 돌려주고 멈춘다.
 *
 * <p>그래서 {@link Universe#markDeleting DELETING 표시}가 맨 먼저이고 anchor(그 행 자체)가 맨 마지막이다.
 * 표시가 서 있는 동안 배정·편집·조립이 전원에게 거부되므로({@link UniverseScopeGuard}·
 * {@link UniverseCrudService}), 반쯤 지워진 범위에 새 행이 들어오지 않는다. System Admin 도 예외가 아닌
 * 이유가 여기 있다 — 지우는 사람이 곧 그 범위에 쓸 수 있는 사람이다.
 *
 * <p><b>지우지 않는 것</b>(누락이 아니라 결정이다):
 * <ul>
 *   <li>대화 기록({@code quvi_session}·{@code quvi_workflow}·{@code quvi_node}) — 영구 보존 정책이고
 *       이 작업은 그 정책을 뒤집지 않는다. 해체 요약에 "남는 수" 로 표시만 한다.
 *   <li>chat 축 표({@code quvi_chat_*}) — 대화에 딸린 주석이고 범위 축으로 매핑되지 않는다. 신고
 *       ({@code quvi_chat_voc})는 예외다 — 범위에 속하고 신고 Issue 를 가리켜 Issue 와 함께 지운다.
 *   <li>Inquiry Purpose 의 기록({@code quvi_inquiry_purpose_choice}·{@code quvi_inquiry_purpose_inquiry})과
 *       Guardrail 이벤트({@code quvi_guardrail_event}) — 누가 왜 무엇을 봤는지와 무엇이 잡혔는지의 감사 근거다.
 *   <li>소스 자체({@code quvi_db_connection}) — 범위가 감싼 재료이지 범위의 소유물이 아니다.
 *       다른 범위가 같은 소스를 쓰고 있을 수 있다.
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UniverseDeletionService {

    private final PlatformTransactionManager transactionManager;
    private final UniverseScopeGuard scopeGuard;
    private final CheckpointVersionService versions;
    private final SettingService settingService;

    private final UniverseRepository universeRepository;
    private final UniverseSourceRepository universeSourceRepository;
    private final UserRepository userRepository;
    private final SessionRepository sessionRepository;
    private final WorkflowRepository workflowRepository;
    private final NodeRepository nodeRepository;
    private final InquiryPurposeChoiceRepository inquiryPurposeChoiceRepository;
    private final InquiryPurposeInquiryRepository inquiryPurposeInquiryRepository;
    private final GuardrailEventRepository guardrailEventRepository;
    private final TextStoreService textStoreService;

    private final SemanticLayerTeardown semanticLayer;
    private final EvalTeardown tests;
    private final SavedArtifactTeardown savedArtifacts;
    private final SuggestionTeardown suggestions;
    private final IssueTeardown issues;
    private final DocumentTeardown documents;
    private final DecodingRuleTeardown decodingRules;
    private final ColumnProfileTeardown columnProfiles;
    private final DecisionTrainingTeardown decisionTraining;
    private final ColumnLabelTeardown columnLabels;
    private final UniverseConfigTeardown universeConfig;

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactionManager);
    }

    // 단계 사이의 순서는 여기서만 정한다(단계 안의 순서는 각 단계가 쥔다) — 새 도메인은 단계 하나를 더해 이 목록에 끼운다.
    private List<UniverseTeardownStep> steps() {
        return List.of(semanticLayer, tests, savedArtifacts, suggestions, issues, documents, decodingRules,
                columnProfiles, decisionTraining, columnLabels, universeConfig);
    }

    /**
     * 지워질 것의 앵커별 수 — 확인 화면이 읽는다. <b>가드도 여기서 잰다</b>: 사람이 이름을 다시 치기
     * 전에 "이건 못 지운다" 를 알아야 하고, 요약을 보여 준 뒤 거절하면 그 확인 절차가 낭비된다.
     */
    public UniverseDeletionSummary preview(Long universeId) {
        scopeGuard.requireSystemAdmin();
        Universe universe = require(universeId);
        UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary = UniverseDeletionSummary.builder()
                .universeId(universeId)
                .name(universe.getName())
                .deleting(universe.isDeleting())
                .blocked(blockedReason(universe, universeRepository.findAll()))
                .assignedUsers(userRepository.findLiveByUniverseId(universeId).size())
                .keptSessions(sessionRepository.countByUniverseId(universeId))
                .keptWorkflows(workflowRepository.countByUniverseId(universeId))
                .keptNodes(nodeRepository.countByWorkflowUniverseId(universeId))
                .keptInquiryPurposeChoices(inquiryPurposeChoiceRepository.countByUniverseId(universeId))
                .keptInquiryPurposeInquiries(inquiryPurposeInquiryRepository.countByUniverseId(universeId))
                .keptGuardrailEvents(guardrailEventRepository.countByUniverseId(universeId))
                .keptDbSources(universeSourceRepository.findByUniverseId(universeId).size());
        steps().forEach(step -> step.count(universeId, summary));
        return summary.build();
    }

    /**
     * 사람이 다시 쓴 이름이 지금 이름과 같을 때만 해체한다 — 사람의 해체 표면이 부른다. 여기서 다시 보는 이유: 화면을 거치지 않는
     * 호출도 같은 둘째 걸음을 지나야 한다.
     */
    public void deleteConfirmed(Long universeId, String typedName) {
        scopeGuard.requireSystemAdmin();
        String name = require(universeId).getName();
        if (typedName == null || !typedName.trim().equals(name)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "다시 입력한 이름이 이 Universe 의 이름과 다릅니다. 해체하지 않았습니다.");
        }
        delete(universeId);
    }

    /**
     * 해체를 실행한다. 단계마다 커밋하고 각 단계는 멱등이라, 중간에 끊긴 뒤 다시 부르면 남은 데부터
     * 이어서 지운다.
     */
    public void delete(Long universeId) {
        scopeGuard.requireSystemAdmin();
        String name = require(universeId).getName();
        log.info("Universe 해체 시작: universeId={}, name='{}'", universeId, name);

        markDeleting(universeId);
        for (UniverseTeardownStep step : steps()) {
            for (Runnable unit : step.deletions(universeId)) {
                tx().executeWithoutResult(status -> unit.run());
            }
        }
        deleteAnchor(universeId, name);

        log.info("Universe 해체 완료: universeId={}, name='{}'", universeId, name);
    }

    // ── 단계 ──────────────────────────────────────────────────────────────────

    /**
     * <b>맨 먼저이고, 되돌리지 않는다.</b> 이 표시가 커밋된 뒤에야 나머지 단계가 시작한다 — 같은
     * 트랜잭션에 넣으면 표시가 보이지 않는 채로 삭제가 돌아, 그 사이 들어온 쓰기가 이미 지난 단계의
     * 자리에 행을 남긴다.
     *
     * <p><b>가드를 여기서, 이 트랜잭션 안에서, Universe 행을 잠근 뒤에 잰다.</b> 밖에서 재고 표시만 여기서
     * 세우면 그 사이에 배정이 들어와 "배정된 사용자가 없다" 는 판정이 커밋 시점에 이미 거짓이 된다. 같은
     * 트랜잭션이어도 잠금이 없으면 마찬가지다 — 배정은 사용자 행만, 표시는 Universe 행만 써서 서로를 보지
     * 못한다. 배정({@link UniverseCrudService#assignInternal})이 같은 행을 잠그므로, 끼어든 배정은 표시를
     * 보고 거부되거나 이 판정에 세어진다.
     */
    private void markDeleting(Long universeId) {
        tx().executeWithoutResult(status -> {
            // 잠금이 이 트랜잭션의 첫 조회여야 한다 — 이유는 저장소 메서드의 계약.
            List<Universe> universes = universeRepository.lockAllForDissolutionMark();
            Universe universe = universes.stream()
                    .filter(u -> u.getUniverseId().equals(universeId))
                    .findFirst()
                    .orElseThrow(() -> UniverseService.notFound(universeId));
            String blocked = blockedReason(universe, universes);
            if (blocked != null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, blocked);
            }
            if (!universe.isDeleting()) {
                universe.markDeleting();
                universeRepository.save(universe);
            }
        });
    }

    /**
     * binding 을 먼저, anchor 를 마지막에. 순서를 뒤집으면 anchor 가 사라진 뒤 남은 binding 이
     * 어느 범위 것인지 물을 수 없고, 그 행들은 어떤 조회에도 안 잡혀 영구 고아가 된다.
     */
    private void deleteAnchor(Long universeId, String name) {
        tx().executeWithoutResult(status -> {
            List<UniverseSource> bindings = universeSourceRepository.findByUniverseId(universeId);
            // Version 기록은 anchor 와 같은 트랜잭션에서 그보다 먼저 남긴다 — anchor 가 먼저 커밋되면 기록이 실패한 해체는
            // 다시 부를 수 없어(require 가 NOT_FOUND) 없는 Universe 가 Resources Version 에 영영 살아 있는 것으로 선다.
            versions.closeUniverse(universeId);
            versions.record(UniverseCrudService.universeItem(universeId, name),
                    VersionState.of("name", name, "dbSourceIds",
                            bindings.stream().map(UniverseSource::getSourceId).toList()), null);
            // Fallback Policy Name 은 binding 행의 컬럼이라 함께 간다. 옛 text_store 칸은 binding id 로만 찾으므로 binding 보다 먼저 지운다.
            textStoreService.deleteByEntityIds(TextStoreEntityType.MASK_POLICY_FALLBACK,
                    bindings.stream().map(binding -> String.valueOf(binding.getUniverseSourceId())).toList());
            universeSourceRepository.deleteAll(bindings);
            universeRepository.findById(universeId).ifPresent(universeRepository::delete);
        });
    }

    // ── 가드 ──────────────────────────────────────────────────────────────────

    /**
     * @param universes 배포의 Universe 전부 — 해체 중인 것 포함
     * @return 해체를 막는 사유. 없으면 {@code null}
     */
    private String blockedReason(Universe universe, List<Universe> universes) {
        Long universeId = universe.getUniverseId();
        // 사람이 서 있으면 지우지 않는다. 판정은 quvi_user.universe_id 하나로만 한다 — 그 컬럼이
        //    배정의 정본이고, session·이력처럼 "그 범위를 지나간 흔적" 은 배정이 아니라서 세지 않는다.
        //    조용히 배정을 풀어 주지 않는 것이 요점이다: 그러면 그 사람은 다음 로그인에서 다른 데이터를
        //    보게 되는데 아무도 그렇게 하기로 결정한 적이 없고, 화면상으로는 그냥 "데이터가 달라졌다" 다.
        //    옮길지 말지는 운영자의 결정이므로 여기서 대신 내리지 않고 이름을 돌려주고 멈춘다.
        List<String> standing = userRepository.findLiveByUniverseId(universeId).stream()
                .map(User::getUserId)
                .toList();
        if (!standing.isEmpty()) {
            return "이 Universe 에 서 있는 사용자가 " + standing.size() + "명 있습니다 — "
                    + "먼저 다른 Universe 로 배정하세요: " + String.join(", ", standing);
        }
        Long deploymentDefault = settingService.deploymentDefaultUniverseId();
        if (universeId.equals(deploymentDefault)) {
            return "배포 기본 Universe 는 해체할 수 없습니다 — 배정이 빈 사용자 전원이 갈 곳을 잃고,"
                    + " 그 상실은 오류가 아니라 빈 결과로 나타나 관측되지 않습니다."
                    + " quvi.default-universe-id 를 먼저 다른 Universe 로 옮기세요.";
        }
        // 마지막 Universe 는 지우지 않는다. 그것이 사라지면 배정할 대상이 아예 없어져 배정 자체가
        //    불가능해지고, 조립도 그 배포에서 다시 시작해야 한다. 그리고 위 "서 있는 사용자" 판정의 안내
        //    ("먼저 다른 Universe 로 배정하세요")가 그 순간 실행 불가능한 지시가 된다 — 옮겨 갈 Universe 가
        //    없기 때문이다. 즉 이 조건이 없으면 그 판정이 막다른 길이 되는 배치가 생긴다.
        //    해체 중인 Universe 는 남는 쪽으로 세지 않는다 — 끊긴 해체도 결국 이어서 지워지므로, 세면 둘이 함께
        //    해체돼 하나도 남지 않는다. 이미 표시가 선 Universe 는 이 판정을 지난 것이라 이어서 지울 때 다시 묻지
        //    않는다: 물으면 다른 Universe 가 먼저 사라진 뒤 그 해체는 영영 반쯤 지워진 채 남는다.
        if (!universe.isDeleting() && Universe.writableIds(universes).size() <= 1) {
            return "마지막 남은 Universe 는 해체할 수 없습니다 — 옮겨 갈 Universe 가 없어져"
                    + " 배정도 조립도 설 자리를 잃습니다.";
        }
        return null;
    }

    private Universe require(Long universeId) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "universeId 가 필요합니다.");
        }
        return universeRepository.findById(universeId)
                .orElseThrow(() -> UniverseService.notFound(universeId));
    }
}
