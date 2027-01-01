package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.agent.EffortPresets;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.ArgumentExpectation;
import com.daquv.quvi.dto.eval.ExpectedCall;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseCurrent;
import com.daquv.quvi.dto.eval.EvalCasePatch;
import com.daquv.quvi.dto.eval.EvalComparisonPatch;
import com.daquv.quvi.dto.eval.EvalComparisonSettings;
import com.daquv.quvi.dto.eval.EvalCaseListResponse;
import com.daquv.quvi.dto.eval.TrajectoryExpectation;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.PromotionBasis;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalCaseToolLimit;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RejectedRowsException;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.daquv.quvi.exception.ExceptionMessage.NOT_FOUND;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.universe.UniverseService;

@Slf4j
@Service
@RequiredArgsConstructor
public class EvalCrudService {

    private final EvalCaseRepository evalCaseRepository;
    private final EvalCaseToolLimitRepository toolLimitRepository;
    private final TextStoreService textStoreService;
    private final ExpressionEvalCaseLabelLoader expressionEvalCaseLabelLoader;
    private final UniverseService universeService;
    private final SettingService settingService;
    // 실제 쪽(자동이면 case_key 가 정한 쪽)은 Eval 도구가 서는 배포, 곧 MCP 서버를 연 배포에만 싣는다 — 화면은 이 칸이 있을 때만
    // 쪽을 그린다.
    @Value("${" + McpServer.PROPERTY_ENABLED + ":false}")
    private boolean evalTools;
    private final EvalCaseVersionService evalCaseVersionService;
    private final EvalProfileService evalProfileService;
    private final EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    private final ObjectProvider<FederationSqlRunner> federationSqlRunner;

    private static final ObjectMapper JSON = JsonMappers.DEFAULT;
    public static final String FIELD_INPUT_QUESTION = "inputQuestion";
    public static final String FIELD_GOLD_SQL = "goldSql";
    public static final String FIELD_DESCRIPTION = "description";
    public static final String FIELD_FOLLOW_UP_TURNS = "followUpTurns";
    public static final String FIELD_ALT_GOLD_SQLS = "altGoldSqls";
    // turn-0 기대 종류와 Gold 실행 좌표는 행의 컬럼이다 — 아래 두 이름은 열린 PR 의 diff 항목과 내보낸 파일(기대 종류만)이 든
    // 칸 이름이라 바꾸지 않는다.
    public static final String FIELD_TURN0_OUTCOME_TYPE = "turn0OutcomeType";
    /** turn-0 의 기대 Trajectory·Prohibited Call. 후속 턴은 각 턴 객체가 같은 이름 필드로 들고 있다. */
    public static final String FIELD_TURN0_TRAJECTORY = "turn0Trajectory";
    public static final String FIELD_TURN0_GOLD_SOURCE_ID = "turn0GoldSourceId";
    /** 등록 질문이 원 발화가 아닐 때 그 원 발화. 없는 행은 질문이 발화 그대로다. */
    public static final String FIELD_SOURCE_UTTERANCE = "sourceUtterance";

    /**
     * NULL 이 "전역 채점 설정을 따름" 인 아홉 칸 — 결과 비교 여섯과 성능 한도 셋. 채점 설정 초기화와 Suggestion 의 「전역 따름으로」가
     * 이 목록으로 같은 칸을 되돌린다. conditionCols·toolLimits 는 전역 폴백이 없어 들지 않는다.
     */
    public static final List<String> GLOBAL_SCORING_FIELDS = List.of("ignoreRowOrder", "ignoreColumnOrder",
            "allowExtraColumn", "allowWiderRange", "codeLabelEquivalent", "tolerance", "maxNl2sqlTimeMs",
            "maxSqlExecTimeMs", "maxTotalToolCalls");

    /** @param versionId null 이면 그 Universe 의 active main 을 읽는다 */
    @Transactional(readOnly = true)
    public List<EvalCaseListResponse> getEvalCases(Long universeId, Long versionId) {
        Long readVersion = evalCaseVersionService.readVersion(versionId, universeId);
        if (readVersion == null) {
            return Collections.emptyList();
        }
        // toItem 이 toolLimits 를 읽으므로 fetch join 으로 한 번에 — LAZY 로 두면 테스트당 1쿼리(N+1).
        List<EvalCase> allTests = evalCaseRepository.findByVersionIdWithToolLimits(readVersion);
        boolean writable = evalCaseVersionService.isWritable(readVersion);
        if (allTests.isEmpty()) {
            return List.of(new EvalCaseListResponse(universeId, List.of(),
                    GlobalEvalSettingsService.globalEvalSettingsOf(settingService.loadSettingOfUniverse(universeId, readVersion)),
                    readVersion, writable));
        }

        List<String> evalCaseIds = allTests.stream()
                .map(t -> String.valueOf(t.getId()))
                .collect(Collectors.toList());
        Map<String, Map<String, String>> textMap = textStoreService.readBatchMultiField(
                TextStoreEntityType.EVAL_CASE, evalCaseIds,
                List.of(FIELD_GOLD_SQL, FIELD_INPUT_QUESTION, FIELD_DESCRIPTION, FIELD_FOLLOW_UP_TURNS, FIELD_ALT_GOLD_SQLS,
                        FIELD_TURN0_TRAJECTORY));

        List<EvalCaseListResponse.EvalCaseItem> items = allTests.stream()
                .map(t -> {
                    Map<String, String> f = textMap.getOrDefault(
                            String.valueOf(t.getId()), Collections.emptyMap());
                    return toItem(t, f.get(FIELD_GOLD_SQL), f.get(FIELD_INPUT_QUESTION), f.get(FIELD_DESCRIPTION),
                            f.get(FIELD_FOLLOW_UP_TURNS), f.get(FIELD_ALT_GOLD_SQLS), f.get(FIELD_TURN0_TRAJECTORY));
                })
                .collect(Collectors.toList());
        return List.of(new EvalCaseListResponse(universeId, items,
                // 상속값은 그 목록의 version 의 채점 기본값이다 — 목록과 다른 version 의 값을 그리면 표시와 적용이 갈린다.
                GlobalEvalSettingsService.globalEvalSettingsOf(
                        settingService.loadSettingOfUniverse(universeId, readVersion)),
                readVersion, writable));
    }

    private EvalCaseListResponse.EvalCaseItem toItem(EvalCase t, String goldSql, String inputQuestion,
            String description, String followUpTurnsJson, String altGoldSqlsJson, String turn0TrajectoryJson) {
        List<EvalCaseRequest.ToolLimit> limits = t.getToolLimits() == null
                ? Collections.emptyList()
                : t.getToolLimits().stream()
                    .map(l -> new EvalCaseRequest.ToolLimit(l.getToolName(), l.getMaxCount()))
                    .collect(Collectors.toList());
        return EvalCaseListResponse.EvalCaseItem.builder()
                .id(t.getId())
                .caseKey(t.getCaseKey())
                .displayNo(t.getDisplayNo())
                .inputQuestion(inputQuestion)
                .goldSql(goldSql)
                .conditionCols(ConditionColsConverter.parse(t.getConditionCols()))
                .ignoreRowOrder(t.getIgnoreRowOrder())
                .ignoreColumnOrder(t.getIgnoreColumnOrder())
                .allowExtraColumn(t.getAllowExtraColumn())
                .allowWiderRange(t.getAllowWiderRange())
                .codeLabelEquivalent(t.getCodeLabelEquivalent())
                .tolerance(t.getTolerance())
                .maxNl2sqlTimeMs(t.getMaxNl2sqlTimeMs())
                .maxSqlExecTimeMs(t.getMaxSqlExecTimeMs())
                .maxTotalToolCalls(t.getMaxTotalToolCalls())
                .toolLimits(limits)
                .description(description)
                .followUpTurns(parseFollowUpTurns(t.getId(), followUpTurnsJson))
                .altGoldSqls(parseAltGoldSqls(t.getId(), altGoldSqlsJson))
                .outcomeType(parseOutcomeType(t.getId(), t.getTurn0OutcomeType()))
                .trajectory(parseTrajectory(t.getId(), turn0TrajectoryJson))
                .goldSourceId(t.getTurn0GoldSourceId())
                .evalProfile(t.getEvalProfile())
                .starterDraw(!starterDrawOff(t))
                .passLevel(passLevelOf(t.getPassLevel()))
                .evalSplit(wireOf(t.getEvalSplit()))
                .effectiveEvalSplit(evalTools ? EvalSplit.of(t.getEvalSplit(), t.getCaseKey()).wire() : null)
                .build();
    }

    private GoldCallExpander goldCallExpander(Long versionId) {
        return new GoldCallExpander(versionId, evalCaseSqlAnalyzer, federationSqlRunner);
    }

    /** 저장된 문자열 → OutcomeType. null/blank/알 수 없는 값 → null(미선언 = PRODUCES_SQL). */
    public static OutcomeType parseOutcomeType(Integer evalCaseId, String raw) {
        OutcomeType parsed = OutcomeType.storedDeclaration(OutcomeType.parse(raw));
        if (parsed == null && raw != null && !raw.isBlank()) {
            log.warn("turn0OutcomeType 파싱 실패 (evalCaseId={}, 미선언 취급): {}", evalCaseId, raw);
        }
        return parsed;
    }

    /**
     * turn-0 기대 종류 → 저장 문자열. <b>PRODUCES_SQL/미선언은 null 로 저장</b> — ⚠️ 값 없는 기존 케이스가 sessionless 경로를 그대로
     * 타게 하려는 의도적 비대칭이다. 기본값을 채우면 전 케이스가 턴 축 경로로 넘어간다.
     */
    private String serializeTurn0OutcomeType(EvalCaseRequest tc) {
        OutcomeType kind = tc.effectiveOutcomeType();
        return kind == OutcomeType.PRODUCES_SQL ? null : kind.name();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AddEvalCasesResponse addEvalCases(AddEvalCasesRequest request) {
        return addEvalCases(request, PromotionBasis.AUTHORED);
    }

    /**
     * 계약: {@code basis} 는 <b>등록을 부르는 코드</b>가 정한다 — 요청 본문에서 오지 않는다.
     * 호출자가 실어 보낼 수 있으면 "검수를 거쳤다" 고 자칭하는 행이 생긴다.
     *
     * <p>트랜잭션이 직접 붙는다 — 다른 빈이 이 진입점으로 곧바로 부르면 행 저장·display_no 잠금·text_store 쓰기·도구 한도 교체가 각자 따로
     * 커밋돼, 중간 실패가 질문·Gold SQL 없는 Eval Case 행을 남기고 잠금도 저장 전에 풀린다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AddEvalCasesResponse addEvalCases(AddEvalCasesRequest request, PromotionBasis basis) {
        return register(request, basis, false);
    }

    /**
     * 운영자의 파일 반입. 계약: 같은 질문 덮어쓰기는 이 진입점만 켤 수 있다 — 수동 등록·검수 승인이 켜면
     * 사람이 쓴 gold 가 덮인다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public AddEvalCasesResponse importEvalCases(AddEvalCasesRequest request, boolean overwriteExisting) {
        return register(request, PromotionBasis.AUTHORED, overwriteExisting);
    }

    private AddEvalCasesResponse register(AddEvalCasesRequest request, PromotionBasis basis, boolean overwrite) {
        Long universeId = request.getUniverseId();
        if (universeService.nameOf(universeId) == null) {
            throw UniverseService.notFound(universeId);
        }
        Long versionId = evalCaseVersionService.requireWritableVersion(request.getVersionId(), universeId);
        normalizeEvalProfiles(universeId, request.getEvalCases());

        List<AddEvalCasesResponse.ParsedRowResult> details = new ArrayList<>();
        List<EvalCaseRequest> validCases = new ArrayList<>();

        // Universe 락은 같은 질문 판정보다 먼저 잡는다 — 뒤에 잡으면 같은 질문을 동시에 올린 두 등록이 서로를 못 본 채 둘 다 선다.
        // 덮어쓰기가 행을 쓰기 전이기도 해야 한다: 행 락을 쥔 채 Universe 락을 기다리면, Universe 락을 쥐고 그 version 의 행을
        // 고치는 삭제의 재배치와 서로를 기다려 데드락이다.
        evalCaseVersionService.lockForDisplayNo(universeId);

        // (universeId, version, inputQuestion) 중복 — "한 질문 = 한 정답". 기본은 거부하고, 덮어쓰기를 켠 반입이면 그
        // 케이스를 이 행으로 고친다(번호·실행 이력 유지). batch 내부의 같은 질문은 어느 쪽이든 뒤의 것을 거부한다.
        Map<String, List<Integer>> existingIds = loadExistingQuestions(versionId);
        Set<String> seenQuestions = new HashSet<>();
        Map<Integer, EvalCaseRequest> overwrites = new LinkedHashMap<>();
        int duplicateCount = 0;

        for (int i = 0; i < request.getEvalCases().size(); i++) {
            EvalCaseRequest tc = request.getEvalCases().get(i);
            try {
                validateEvalCase(tc);
                String question = canonicalQuestion(tc.getInputQuestion());
                if (!seenQuestions.add(question)) {
                    duplicateCount++;
                    throw new BusinessException(ExceptionMessage.DUPLICATE_EVAL_CASE);
                }
                List<Integer> sameQuestion = existingIds.get(question);
                if (sameQuestion != null && !overwrite) {
                    duplicateCount++;
                    throw new BusinessException(ExceptionMessage.DUPLICATE_EVAL_CASE);
                }
                if (sameQuestion != null) {
                    // I59 이전에 쌓인 중복은 어느 것이 정답인지 시스템이 모른다 — 고르지 않는다.
                    if (sameQuestion.size() > 1) {
                        throw new BusinessException(ExceptionMessage.AMBIGUOUS_DUPLICATE_EVAL_CASE);
                    }
                    // updateEvalCase 도 같은 판정을 하지만 그건 행 루프 뒤라 batch 전체를 행 번호 없이 무른다 — 여기서 이 행만 거절한다.
                    requireReasonForNewAlternatives(tc.getAltGoldSqls(), storedAlternatives(sameQuestion.get(0)));
                    overwrites.put(sameQuestion.get(0), tc);
                } else {
                    requireReasonForNewAlternatives(tc.getAltGoldSqls(), List.of());
                    validCases.add(tc);
                }
                details.add(new AddEvalCasesResponse.ParsedRowResult(
                        i + 1, tc.getInputQuestion(), null));
            } catch (Exception e) {
                details.add(new AddEvalCasesResponse.ParsedRowResult(
                        i + 1, tc.getInputQuestion(), rowFailureMessage(e)));
            }
        }

        if (validCases.isEmpty() && overwrites.isEmpty()) {
            // 전부 중복이면 그 사유를 그대로 전달해 운영자가 기존 케이스를 정리하게 한다.
            // 어느 쪽이든 행별 사유를 함께 실어 보낸다 — 한 줄 요약만으로는 어느 행을 고칠지 모른다.
            ExceptionMessage reason = duplicateCount == request.getEvalCases().size()
                    ? ExceptionMessage.DUPLICATE_EVAL_CASE
                    : ExceptionMessage.NO_VALID_EVAL_CASE;
            throw new RejectedRowsException(reason, new AddEvalCasesResponse(false, null, 0, 0, null, details, null));
        }

        // 편집 화면과 같은 경로 — 캐시 갱신 규칙이 두 벌이 되지 않게 한다. 다만 편집 경로는 빈 Eval Profile·Pass 단계·Eval 쪽을
        // "그대로 둠" 으로 읽는데, 시트는 그 칸을 싣는 형식이라 비었으면 "없음"(Eval 쪽은 자동) 이다 — 덮어쓴 행은 파일의 그 행이 된다(TI-I59).
        GoldCallExpander expander = goldCallExpander(versionId);
        overwrites.forEach((id, tc) -> {
            if (tc.getEvalProfile() == null) {
                tc.setEvalProfile("");
            }
            if (tc.getPassLevel() == null) {
                tc.setPassLevel("");
            }
            if (tc.getEvalSplit() == null) {
                tc.setEvalSplit("");
            }
            updateCase(evalCaseVersionService.requireWritableCase(id), tc, expander);
        });
        if (validCases.isEmpty()) {
            return new AddEvalCasesResponse(true, overwrites.size() + "개의 Eval Case 를 덮어썼습니다.",
                    0, overwrites.size(), null, details, List.of());
        }

        // display_no 는 append-only — 그 version 의 max+1 부터 batch 순서대로 부여.
        int nextDisplayNo = evalCaseVersionService.nextDisplayNo(versionId);
        List<EvalCase> tests = new ArrayList<>(validCases.size());
        for (EvalCaseRequest tc : validCases) {
            // 평가설정 7항목은 요청값을 그대로 쓴다 — 미지정(null)은 "전역 따름"이라는 값이라
            // 여기서 기본값으로 바꾸지 않는다(update 경로와 동일 규칙). 표시=적용은 화면이 상속값을
            // "전역 따름 (값)"으로 그려서 맞춘다.
            tests.add(EvalCase.builder()
                    .universeId(universeId)
                    .versionId(versionId)
                    .caseKey(EvalCaseVersionService.newCaseKey())
                    .displayNo(nextDisplayNo++)
                    .ignoreRowOrder(tc.getIgnoreRowOrder())
                    .ignoreColumnOrder(tc.getIgnoreColumnOrder())
                    .allowExtraColumn(tc.getAllowExtraColumn())
                    .allowWiderRange(tc.getAllowWiderRange())
                    .codeLabelEquivalent(tc.getCodeLabelEquivalent())
                    .tolerance(tc.getTolerance())
                    .conditionCols(ConditionColsConverter.serialize(tc.getConditionCols()))
                    .maxNl2sqlTimeMs(tc.getMaxNl2sqlTimeMs())
                    .maxSqlExecTimeMs(tc.getMaxSqlExecTimeMs())
                    .maxTotalToolCalls(tc.getMaxTotalToolCalls())
                    .passLevel(EffortPresets.requireKnown(tc.getPassLevel()))
                    .evalSplit(requireEvalSplit(tc.getEvalSplit()))
                    // Eval Profile 은 normalizeEvalProfiles 가 이미 다듬었다.
                    .evalProfile(caseProfileColumn(tc.getEvalProfile()))
                    .starterDraw(starterDrawColumn(tc.getStarterDraw()))
                    .promotionBasis(basis)
                    .build());
        }
        List<EvalCase> saved = evalCaseRepository.saveAll(tests);
        List<RecomputeEntry> recomputes = new ArrayList<>(saved.size());
        List<AddEvalCasesResponse.AddedCase> addedCases = new ArrayList<>(saved.size());
        for (int i = 0; i < saved.size(); i++) {
            EvalCase s = saved.get(i);
            addedCases.add(new AddEvalCasesResponse.AddedCase(s.getId(), s.getDisplayNo()));
            EvalCaseRequest tc = validCases.get(i);
            recomputes.add(writeCaseTexts(s, tc, tc.getGoldSourceId(), expander));
            // 등록에만 있는 칸 — 원 발화는 등록을 부르는 코드가 채운다.
            textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(s.getId()),
                    FIELD_SOURCE_UTTERANCE, tc.getSourceUtterance());
        }

        String message = saved.size() + "개의 Eval Case 가 추가되었습니다."
                + (overwrites.isEmpty() ? "" : " " + overwrites.size() + "개는 덮어썼습니다.");
        // afterCommit: 각 evalCaseId 별 incremental cache recompute. txn rollback 시 cache 변경
        // 없음, HTTP 호출이 DB 커넥션을 잡지 않음.
        scheduleLabelCacheRecompute(versionId, recomputes);
        return new AddEvalCasesResponse(true, message, saved.size(), overwrites.size(), null, details, addedCases);
    }

    /**
     * 한 행이라도 등록되지 않은 Eval Profile 을 가리키면 아무것도 저장하지 않는다 — 행마다 거르면 이름을 잘못 적은
     * 행만 조용히 빠진 채 나머지가 올라가고, 그 행이 없어진 것을 아무도 모른다.
     */
    private void normalizeEvalProfiles(Long universeId, List<EvalCaseRequest> cases) {
        if (cases == null || cases.stream().allMatch(tc -> tc.getEvalProfile() == null || tc.getEvalProfile().isBlank())) {
            return;
        }
        Set<String> registered = evalProfileService.names(universeId);
        List<String> errors = new ArrayList<>();
        for (int i = 0; i < cases.size(); i++) {
            EvalCaseRequest tc = cases.get(i);
            try {
                tc.setEvalProfile(EvalProfileService.normalizeCaseProfile(registered, tc.getEvalProfile()));
            } catch (BusinessException e) {
                errors.add((i + 1) + "번째: " + e.getMessage());
            }
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    String.join(" / ", errors.subList(0, Math.min(3, errors.size())))
                            + (errors.size() > 3 ? " 외 " + (errors.size() - 3) + "건" : ""));
        }
    }

    // 가리키지 않으면 null 이다 — 빈 문자열이 남으면 목록·삭제 검사가 "가리킴" 으로 읽는다.
    private static String caseProfileColumn(String evalProfile) {
        return evalProfile == null || evalProfile.isBlank() ? null : evalProfile.trim();
    }

    /** {@code null} 은 저장값을 그대로 둔다, 빈 문자열은 지운다. 네 단계가 아닌 이름은 거절한다. 저장은 호출자가 한다. */
    private static void applyPassLevel(EvalCase evalCase, String passLevel) {
        if (passLevel != null) {
            evalCase.setPassLevel(EffortPresets.requireKnown(passLevel));
        }
    }

    private static final Set<String> AUTOMATIC_EVAL_SPLIT = Set.of("auto", "automatic");

    /** 자동(NULL)으로 되돌리자는 값인가 — 빈 문자열과 {@code auto}. */
    public static boolean meansAutomaticEvalSplit(String value) {
        return value.isBlank() || AUTOMATIC_EVAL_SPLIT.contains(value.strip().toLowerCase(Locale.ROOT));
    }

    /** 사람이 정한 Eval 의 쪽 — null 이거나 자동이면 null. 두 쪽이 아닌 값은 거절한다. */
    public static EvalSplit requireEvalSplit(String requested) {
        if (requested == null || meansAutomaticEvalSplit(requested)) {
            return null;
        }
        EvalSplit split = EvalSplit.parse(requested);
        if (split == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "evalSplit must be train or heldOut, or empty for automatic: " + requested);
        }
        return split;
    }

    /** {@code null} 은 저장값을 그대로 둔다. 저장은 호출자가 한다. */
    private static void applyEvalSplit(EvalCase evalCase, String evalSplit) {
        if (evalSplit != null) {
            evalCase.setEvalSplit(requireEvalSplit(evalSplit));
        }
    }

    private static String wireOf(EvalSplit split) {
        return split == null ? null : split.wire();
    }

    /** Pass 단계로 읽을 값 — 없거나 지금 단계 이름이 아니면(파일에 실린 옛 값) null. */
    public static String passLevelOf(String stored) {
        try {
            return EffortPresets.requireKnown(stored);
        } catch (BusinessException e) {
            return null;
        }
    }

    /**
     * {@code null} 은 저장값을 그대로 둔다 — 이 칸을 모르는 호출자(파일 덮어쓰기·Suggestion 적용)가 뺀 것을 되살리지 않게.
     * 저장은 호출자가 한다.
     */
    private static void applyStarterDraw(EvalCase evalCase, Boolean starterDraw) {
        if (starterDraw == null) return;
        evalCase.setStarterDraw(starterDrawColumn(starterDraw));
    }

    /** 컬럼에 쓸 값 — 뽑히는 쪽은 null 이다. 기본값이 null 이라야 이 칸이 생기기 전 케이스와 같은 값이 된다. */
    public static Boolean starterDrawColumn(Boolean starterDraw) {
        return Boolean.FALSE.equals(starterDraw) ? Boolean.FALSE : null;
    }

    public static boolean starterDrawOff(EvalCase evalCase) {
        return Boolean.FALSE.equals(evalCase.getStarterDraw());
    }

    /**
     * 발화의 정본 표기 — 앞뒤 공백만 걷는다.
     *
     * <p><b>계약: Starter Question 이 본문을 다듬는 규칙과 같아야 한다.</b> 한쪽만 다듬으면 같은 문장이
     * 한쪽에서는 "gold 가 뒷받침한다" 로 보이고 다른 쪽에서는 새 case 로 등록된다 — 그 어긋남은
     * 아무 오류도 내지 않아 누구도 발견하지 못한다.
     */
    static String canonicalQuestion(String question) {
        return question == null ? null : question.trim();
    }

    /**
     * dedup 대상 — 이 version 에 이미 등록된 gold 케이스의 정본 질문 → 그 케이스 id 들. 값이 여럿이면
     * I59 이전에 쌓인 중복이다. inputQuestion 은 text_store 라 readBatch(1 query, N+1 없음)로 모은다.
     *
     * <p><b>dedup 키 scope 는 (Universe, version)</b> — 같은 Eval Case 가 version 마다 한 행씩 있다. 이 판정은
     * 쓰는 시점의 것이라, 두 Branch 가 같은 질문을 따로 더하면 둘 다 merge 된 main 에 두 행이 선다.
     */
    private Map<String, List<Integer>> loadExistingQuestions(Long versionId) {
        List<Integer> ids = evalCaseRepository.findIdsByVersionId(versionId);
        if (ids.isEmpty()) return new HashMap<>();
        List<String> entityIds = ids.stream().map(String::valueOf).collect(Collectors.toList());
        Map<String, String> byId = textStoreService.readBatch(
                TextStoreEntityType.EVAL_CASE, entityIds, FIELD_INPUT_QUESTION);
        Map<String, List<Integer>> byQuestion = new HashMap<>();
        byId.forEach((id, question) -> byQuestion
                .computeIfAbsent(canonicalQuestion(question), q -> new ArrayList<>())
                .add(Integer.valueOf(id)));
        return byQuestion;
    }

    @Transactional
    public void updateEvalCase(Integer id, EvalCaseRequest request) {
        EvalCase evalCase = evalCaseVersionService.requireWritableCase(id);
        String question = canonicalQuestion(request.getInputQuestion());
        if (question != null && !question.isEmpty() && !question.equals(textStoreService.read(
                TextStoreEntityType.EVAL_CASE, String.valueOf(evalCase.getId()), FIELD_INPUT_QUESTION))) {
            requireNoOtherCaseAsks(evalCase, question);
        }
        updateCase(evalCase, request, goldCallExpander(evalCase.getVersionId()));
    }

    // 화면 편집과 Suggestion 카드 편집이 함께 쓴다 — 한쪽만 거르면 같은 이름 바꾸기가 경로에 따라 받아지기도 한다.
    private void requireNoOtherCaseAsks(EvalCase evalCase, String question) {
        List<Integer> same = loadExistingQuestions(evalCase.getVersionId()).get(question);
        if (same != null && same.stream().anyMatch(other -> !other.equals(evalCase.getId()))) {
            throw new BusinessException(ExceptionMessage.DUPLICATE_EVAL_CASE);
        }
    }

    private void updateCase(EvalCase evalCase, EvalCaseRequest request, GoldCallExpander expander) {
        validateEvalCase(request);
        requireReasonForNewAlternatives(request.getAltGoldSqls(), storedAlternatives(evalCase.getId()));
        evalCase.update(request.getIgnoreRowOrder(), request.getIgnoreColumnOrder(),
                request.getAllowExtraColumn(), request.getAllowWiderRange(), request.getCodeLabelEquivalent(),
                request.getTolerance());
        evalCase.setConditionCols(ConditionColsConverter.serialize(request.getConditionCols()));
        evalCase.setMaxNl2sqlTimeMs(request.getMaxNl2sqlTimeMs());
        evalCase.setMaxSqlExecTimeMs(request.getMaxSqlExecTimeMs());
        evalCase.setMaxTotalToolCalls(request.getMaxTotalToolCalls());
        // Pass 단계는 null 이면 그대로 둔다 — 빈 문자열이 지운다.
        applyPassLevel(evalCase, request.getPassLevel());
        applyEvalSplit(evalCase, request.getEvalSplit());
        // Eval Profile 은 null 이면 그대로 둔다 — 이 칸을 모르는 호출자가 뺀 것을 지우지 않게.
        if (request.getEvalProfile() != null) {
            evalCase.setEvalProfile(caseProfileColumn(EvalProfileService.normalizeCaseProfile(
                    evalProfileService.names(evalCase.getUniverseId()), request.getEvalProfile())));
        }
        applyStarterDraw(evalCase, request.getStarterDraw());
        evalCaseRepository.save(evalCase);
        // 편집 요청은 좌표를 안 실을 수 있다(저작 화면에 그 입력이 없다) — null 을 그대로 쓰면 편집
        // 한 번에 좌표가 사라지므로 저장돼 있던 값을 먼저 본다. 후속 turn 도 같다.
        String key = String.valueOf(evalCase.getId());
        Long goldSourceId = request.getGoldSourceId() != null
                ? request.getGoldSourceId()
                : evalCase.getTurn0GoldSourceId();
        if (request.getFollowUpTurns() != null && !request.getFollowUpTurns().isEmpty()) {
            request.setFollowUpTurns(keepTurnDeclarations(request.getFollowUpTurns(), parseFollowUpTurns(
                    evalCase.getId(), textStoreService.read(TextStoreEntityType.EVAL_CASE, key, FIELD_FOLLOW_UP_TURNS)),
                    false));
        }
        // 원 발화는 등록 때만 쓴다.
        RecomputeEntry recompute = writeCaseTexts(evalCase, request, goldSourceId, expander);
        scheduleLabelCacheRecompute(evalCase.getVersionId(), List.of(recompute));
    }

    /**
     * 등록과 편집이 함께 쓰는 칸 — 칸을 더하면 여기에 더한다. 두 경로가 다르게 다루는 칸(원 발화·Eval Profile)과
     * 실행 좌표의 출처는 호출자가 정한다. 캐시 재계산은 저장한 문장으로 해야 하므로 그 항목을 돌려준다 — 요청의
     * 원문(공백·EXPRESSION 호출)으로 재계산하면 증분 캐시가 같은 데이터를 처음부터 다시 쌓은 것과 달라진다.
     */
    private RecomputeEntry writeCaseTexts(EvalCase row, EvalCaseRequest tc, Long goldSourceId,
                                          GoldCallExpander expander) {
        String key = String.valueOf(row.getId());
        String storedGold = expander.expand(tc.getGoldSql());
        String storedQuestion = canonicalQuestion(tc.getInputQuestion());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, key, FIELD_GOLD_SQL, storedGold);
        textStoreService.write(TextStoreEntityType.EVAL_CASE, key, FIELD_INPUT_QUESTION, storedQuestion);
        textStoreService.write(TextStoreEntityType.EVAL_CASE, key, FIELD_DESCRIPTION, tc.getDescription());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, key,
                FIELD_FOLLOW_UP_TURNS, serializeFollowUpTurns(expander, tc.getFollowUpTurns()));
        textStoreService.write(TextStoreEntityType.EVAL_CASE, key,
                FIELD_ALT_GOLD_SQLS, serializeAltGoldSqls(expander, tc.getAltGoldSqls()));
        textStoreService.write(TextStoreEntityType.EVAL_CASE, key,
                FIELD_TURN0_TRAJECTORY, serializeTrajectory(tc.getTrajectory()));
        row.setTurn0OutcomeType(serializeTurn0OutcomeType(tc));
        row.setTurn0GoldSourceId(resolveGoldSourceId(goldSourceId, row.getUniverseId()));
        evalCaseRepository.save(row);
        replaceToolLimits(row.getId(), tc.getToolLimits());
        return new RecomputeEntry(Long.valueOf(row.getId()), storedQuestion, storedGold);
    }

    public EvalComparisonSettings readComparison(Integer id) {
        EvalCase t = evalCaseRepository.findById(id).orElseThrow(() -> new BusinessException(NOT_FOUND));
        return comparisonOf(t);
    }

    /** 결과 비교 설정만 바꾼다 — 넘긴 칸만, 질문·Gold SQL·성능 임계값·도구 상한은 그대로. */
    @Transactional
    public EvalComparisonSettings updateComparison(Integer id, EvalComparisonPatch patch) {
        EvalCase t = evalCaseVersionService.requireWritableCase(id);
        if (patch == null || patch.isEmpty()) {
            return comparisonOf(t);
        }
        if (patch.getTolerance() != null && (patch.getTolerance().isNaN() || patch.getTolerance() < 0)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "tolerance must be 0 or more");
        }
        if (patch.getConditionCols() != null && patch.getConditionCols().stream().anyMatch(c -> c == null || c < 0)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "conditionCols are 0-based column positions");
        }
        Boolean rowOrder = patch.getIgnoreRowOrder() != null ? patch.getIgnoreRowOrder() : t.getIgnoreRowOrder();
        Boolean colOrder = patch.getIgnoreColumnOrder() != null ? patch.getIgnoreColumnOrder() : t.getIgnoreColumnOrder();
        Boolean extra = patch.getAllowExtraColumn() != null ? patch.getAllowExtraColumn() : t.getAllowExtraColumn();
        Boolean wider = patch.getAllowWiderRange() != null ? patch.getAllowWiderRange() : t.getAllowWiderRange();
        Boolean codeLabel = patch.getCodeLabelEquivalent() != null ? patch.getCodeLabelEquivalent() : t.getCodeLabelEquivalent();
        Double tolerance = patch.getTolerance() != null ? patch.getTolerance() : t.getTolerance();
        String conditionCols = patch.getConditionCols() != null
                ? ConditionColsConverter.serialize(patch.getConditionCols()) : t.getConditionCols();
        boolean changed = !Objects.equals(rowOrder, t.getIgnoreRowOrder())
                || !Objects.equals(colOrder, t.getIgnoreColumnOrder())
                || !Objects.equals(extra, t.getAllowExtraColumn())
                || !Objects.equals(wider, t.getAllowWiderRange())
                || !Objects.equals(codeLabel, t.getCodeLabelEquivalent())
                || !Objects.equals(tolerance, t.getTolerance())
                || !Objects.equals(conditionCols, t.getConditionCols());
        if (!changed) {
            return comparisonOf(t);
        }
        t.update(rowOrder, colOrder, extra, wider, codeLabel, tolerance);
        t.setConditionCols(conditionCols);
        evalCaseRepository.save(t);
        return comparisonOf(t);
    }

    public EvalCaseCurrent readCurrent(Integer id) {
        EvalCase t = evalCaseRepository.findById(id).orElseThrow(() -> new BusinessException(NOT_FOUND));
        String key = String.valueOf(t.getId());
        return new EvalCaseCurrent(
                textStoreService.read(TextStoreEntityType.EVAL_CASE, key, FIELD_GOLD_SQL),
                comparisonOf(t),
                parseAltGoldSqls(t.getId(), textStoreService.read(TextStoreEntityType.EVAL_CASE, key, FIELD_ALT_GOLD_SQLS)),
                parseFollowUpTurns(t.getId(), textStoreService.read(TextStoreEntityType.EVAL_CASE, key, FIELD_FOLLOW_UP_TURNS)),
                textStoreService.read(TextStoreEntityType.EVAL_CASE, key, FIELD_DESCRIPTION),
                t.getMaxNl2sqlTimeMs(),
                t.getMaxSqlExecTimeMs(),
                t.getMaxTotalToolCalls(),
                toolLimitRepository.findByEvalCaseId(t.getId()).stream()
                        .map(l -> new EvalCaseRequest.ToolLimit(l.getToolName(), l.getMaxCount()))
                        .collect(Collectors.toList()),
                passLevelOf(t.getPassLevel()),
                wireOf(t.getEvalSplit()));
    }

    /**
     * Suggestion 카드가 바꿀 수 있는 칸의 부분 변경 — 넘긴 칸만. 그 케이스가 사는 version 이 Branch 여야 한다. 질문은 같은
     * version 의 다른 케이스와 겹치면 거부한다(한 질문 = 한 정답). 질문이나 Gold SQL 이 바뀌면 전체 편집과 같은 뒤처리(중복 지문·라벨 캐시)가 따른다.
     */
    @Transactional
    public EvalCaseCurrent updatePartial(Integer id, EvalCasePatch patch) {
        EvalCase t = evalCaseVersionService.requireWritableCase(id);
        if (patch == null) {
            return readCurrent(id);
        }
        requirePositiveThresholds(patch.getMaxNl2sqlTimeMs(), patch.getMaxSqlExecTimeMs(), patch.getMaxTotalToolCalls());
        List<String> followGlobal = requireResettable(patch);
        String key = String.valueOf(t.getId());
        GoldCallExpander expander = goldCallExpander(t.getVersionId());
        String question = canonicalQuestion(patch.getQuestion());
        String goldSql = patch.getGoldSql() == null || patch.getGoldSql().isBlank() ? null
                : expander.expand(patch.getGoldSql().trim());
        String storedQuestion = textStoreService.read(TextStoreEntityType.EVAL_CASE, key, FIELD_INPUT_QUESTION);
        String storedGold = textStoreService.read(TextStoreEntityType.EVAL_CASE, key, FIELD_GOLD_SQL);
        boolean questionChanged = question != null && !question.isEmpty() && !question.equals(storedQuestion);
        boolean goldChanged = goldSql != null && !goldSql.equals(storedGold);
        if (questionChanged) {
            requireNoOtherCaseAsks(t, question);
            textStoreService.write(TextStoreEntityType.EVAL_CASE, key, FIELD_INPUT_QUESTION, question);
        }
        if (goldChanged) {
            textStoreService.write(TextStoreEntityType.EVAL_CASE, key, FIELD_GOLD_SQL, goldSql);
        }
        if (patch.getFollowUpTurns() != null) {
            List<FollowUpTurn> turns = keepTurnDeclarations(patch.getFollowUpTurns(),
                    parseFollowUpTurns(t.getId(), textStoreService.read(TextStoreEntityType.EVAL_CASE, key, FIELD_FOLLOW_UP_TURNS)),
                    true);
            EvalCaseRequest check = new EvalCaseRequest();
            check.setInputQuestion(questionChanged ? question : storedQuestion);
            check.setGoldSql(goldChanged ? goldSql : storedGold);
            check.setFollowUpTurns(turns);
            validateEvalCase(check);
            textStoreService.write(TextStoreEntityType.EVAL_CASE, key, FIELD_FOLLOW_UP_TURNS, serializeFollowUpTurns(expander, turns));
        }
        if (patch.getAltGoldSqls() != null) {
            requireReasonForNewAlternatives(patch.getAltGoldSqls(), parseAltGoldSqls(t.getId(),
                    textStoreService.read(TextStoreEntityType.EVAL_CASE, key, FIELD_ALT_GOLD_SQLS)));
            textStoreService.write(TextStoreEntityType.EVAL_CASE, key, FIELD_ALT_GOLD_SQLS,
                    serializeAltGoldSqls(expander, patch.getAltGoldSqls()));
        }
        if (patch.getDescription() != null) {
            textStoreService.write(TextStoreEntityType.EVAL_CASE, key, FIELD_DESCRIPTION,
                    patch.getDescription().isBlank() ? null : patch.getDescription().trim());
        }
        if (patch.getMaxNl2sqlTimeMs() != null || patch.getMaxSqlExecTimeMs() != null
                || patch.getMaxTotalToolCalls() != null) {
            if (patch.getMaxNl2sqlTimeMs() != null) t.setMaxNl2sqlTimeMs(patch.getMaxNl2sqlTimeMs());
            if (patch.getMaxSqlExecTimeMs() != null) t.setMaxSqlExecTimeMs(patch.getMaxSqlExecTimeMs());
            if (patch.getMaxTotalToolCalls() != null) t.setMaxTotalToolCalls(patch.getMaxTotalToolCalls());
            evalCaseRepository.save(t);
        }
        if (patch.getToolLimits() != null) {
            replaceToolLimits(t.getId(), patch.getToolLimits());
        }
        if (patch.getPassLevel() != null) {
            applyPassLevel(t, patch.getPassLevel());
            evalCaseRepository.save(t);
        }
        if (patch.getEvalSplit() != null) {
            applyEvalSplit(t, patch.getEvalSplit());
            evalCaseRepository.save(t);
        }
        updateComparison(id, patch.getComparison());
        if (!followGlobal.isEmpty()) {
            followGlobal.forEach(field -> followGlobal(t, field));
            evalCaseRepository.save(t);
        }
        if (questionChanged || goldChanged) {
            scheduleLabelCacheRecompute(t.getVersionId(), List.of(new RecomputeEntry(Long.valueOf(t.getId()),
                    questionChanged ? question : storedQuestion, goldChanged ? goldSql : storedGold)));
        }
        return readCurrent(id);
    }

    /**
     * 통째로 바뀌는 후속 turn 에 이미 붙어 있던 선언(실행 좌표, {@code withTrajectory} 면 기대 Trajectory 도)을 잇는다 —
     * 같은 자리의 turn 이 같은 질문이고 새 turn 이 그 칸을 비웠을 때만. 그 칸을 싣지 않는 요청(Suggestion, 좌표 입력이 없는
     * 편집 화면)이 잇지 않으면 질문 하나 고치는 저장이 선언을 말없이 지운다.
     *
     * <p>trap: 편집 화면은 기대 Trajectory 를 싣고 null 이 "선언을 지웠다" 라서, 그 경로에서 Trajectory 를 이으면 지운 선언이
     * 되살아난다 — 그래서 Trajectory 는 그 칸을 아예 싣지 않는 호출자만 {@code withTrajectory} 로 잇는다.
     */
    private static List<FollowUpTurn> keepTurnDeclarations(List<FollowUpTurn> next, List<FollowUpTurn> stored,
                                                           boolean withTrajectory) {
        List<FollowUpTurn> merged = new ArrayList<>();
        for (int i = 0; i < next.size(); i++) {
            FollowUpTurn turn = next.get(i);
            if (turn == null) continue;
            FollowUpTurn before = sameTurnBefore(turn, stored, i);
            if (before != null) {
                if (withTrajectory && turn.getTrajectory() == null) turn.setTrajectory(before.getTrajectory());
                if (turn.getGoldSourceId() == null) turn.setGoldSourceId(before.getGoldSourceId());
            }
            merged.add(turn);
        }
        return merged;
    }

    private static FollowUpTurn sameTurnBefore(FollowUpTurn turn, List<FollowUpTurn> stored, int i) {
        FollowUpTurn before = i < stored.size() ? stored.get(i) : null;
        return before != null && Objects.equals(canonicalQuestion(before.getQuestion()),
                canonicalQuestion(turn.getQuestion())) ? before : null;
    }

    /**
     * {@link #updatePartial} 이 후속 turn 을 {@code next} 로 바꾼 뒤 turn 마다 남을 실행 좌표 — {@code next} 와 같은 자리이고,
     * 지목이 없는 turn 은 null 이다. 저장 전에 Gold 를 채점과 같은 곳에서 돌려 보는 자리가 쓴다.
     *
     * @param next null 이면 후속 turn 은 바꾸지 않는다 — 빈 목록을 준다
     */
    public static List<Long> goldSourceIdsAfterEdit(List<FollowUpTurn> next, List<FollowUpTurn> stored) {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; next != null && i < next.size(); i++) {
            FollowUpTurn turn = next.get(i);
            FollowUpTurn before = turn == null || stored == null ? null : sameTurnBefore(turn, stored, i);
            Long own = turn == null ? null : turn.getGoldSourceId();
            ids.add(own != null || before == null ? own : before.getGoldSourceId());
        }
        return ids;
    }

    private EvalComparisonSettings comparisonOf(EvalCase t) {
        return EvalComparisonSettings.builder()
                .id(t.getId())
                .displayNo(t.getDisplayNo())
                .question(textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), FIELD_INPUT_QUESTION))
                .conditionCols(ConditionColsConverter.parse(t.getConditionCols()))
                .ignoreRowOrder(t.getIgnoreRowOrder())
                .ignoreColumnOrder(t.getIgnoreColumnOrder())
                .allowExtraColumn(t.getAllowExtraColumn())
                .allowWiderRange(t.getAllowWiderRange())
                .codeLabelEquivalent(t.getCodeLabelEquivalent())
                .tolerance(t.getTolerance())
                .build();
    }

    /**
     * 채점 설정 9항목(결과비교 6 + 성능 임계값 3)을 NULL = "전역 따름" 으로 되돌린다.
     * {@code conditionCols}·{@code toolLimits} 는 건드리지 않는다 — 그 둘은 전역 폴백이 없어
     * 비우면 선언이 사라질 뿐이다.
     *
     * <p>이 액션이 존재하는 이유: 2026-06-30 ~ 2026-08-27 사이에 만들어진 케이스는 저장 경로가
     * null 을 기본값으로 바꿔 놓아, 운영자가 지정한 적 없는 값을 들고 있다. 시스템은 그 값이
     * 자동 채움인지 의도된 지정인지 구별할 수 없으므로 되돌리기는 사람이 실행한다.
     *
     * @param evalCaseIds null/빈 값이면 그 Branch 의 전 케이스. 지정하면 그중 이 Branch 에
     *                속한 것만 — 다른 version 의 id 가 섞여 와도 건드리지 않는다.
     * @return 실제로 되돌린 케이스 수
     */
    @Transactional
    public int resetEvalSettings(Long universeId, Long versionId, Collection<Integer> evalCaseIds) {
        Long target = evalCaseVersionService.requireWritableVersion(versionId, universeId);
        List<EvalCase> targets = evalCaseRepository.findByVersionIdOrderByIdAsc(target);
        if (evalCaseIds != null && !evalCaseIds.isEmpty()) {
            Set<Integer> wanted = new HashSet<>(evalCaseIds);
            targets = targets.stream()
                    .filter(t -> wanted.contains(t.getId()))
                    .collect(Collectors.toList());
        }
        if (targets.isEmpty()) return 0;
        for (EvalCase t : targets) {
            GLOBAL_SCORING_FIELDS.forEach(field -> followGlobal(t, field));
        }
        evalCaseRepository.saveAll(targets);
        return targets.size();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteEvalCases(Set<Integer> ids) {
        if (ids.isEmpty()) return;
        // 쓰기 판정은 행마다 그 행의 version 이 한다 — 한 건이라도 거부되면 아무것도 지우지 않는다.
        List<EvalCase> rows = evalCaseVersionService.requireWritableCases(ids);
        if (rows.isEmpty()) return;
        // 삭제 전에 영향 받는 (version, evalCaseId) 를 모아둔다 — 삭제 후엔 조회 불가.
        Map<Long, Set<Long>> evalCaseIdsByVersion = new HashMap<>();
        Map<Long, Long> universeByVersion = new HashMap<>();
        Set<Integer> rowIds = new HashSet<>();
        for (EvalCase t : rows) {
            rowIds.add(t.getId());
            evalCaseIdsByVersion.computeIfAbsent(t.getVersionId(), k -> new HashSet<>()).add(Long.valueOf(t.getId()));
            universeByVersion.put(t.getVersionId(), t.getUniverseId());
        }
        // Universe 행 락이 display_no 를 쓰는 모든 경로의 첫 걸음이다(TI-C3) — 행을 지워 행 락을 쥐기 전에 잡는다. 순서가 뒤집히면
        // 같은 version 의 두 삭제가 서로의 행 락과 Universe 락을 맞물려 기다린다. 여러 Universe 면 universeId 오름차순이다.
        universeByVersion.values().stream().distinct().sorted().forEach(evalCaseVersionService::lockForDisplayNo);
        evalCaseVersionService.purgeRows(rowIds);
        evalCaseVersionService.deleteRows(rowIds);
        // 삭제로 생긴 빈 칸을 즉시 메운다 — bulk 삭제는 곧바로 DB 에 나가므로 renumber 가 지운 행을 다시 읽지 않는다.
        // universeId 오름차순 — renumberDense 가 Universe 행을 잠그므로, 여러 Universe 에 걸친
        // 삭제끼리 락 순서가 갈리면 데드락이 된다.
        List<Long> versions = new ArrayList<>(evalCaseIdsByVersion.keySet());
        versions.sort(Comparator.comparing((Long v) -> universeByVersion.get(v)).thenComparing(v -> v));
        for (Long versionId : versions) {
            evalCaseVersionService.renumberDense(universeByVersion.get(versionId), versionId);
        }
        // afterCommit: evalCaseId 단위 incremental cache 정리. 전체 invalidate 회피.
        scheduleLabelCacheRemove(evalCaseIdsByVersion);
    }

    /**
     * 범위 해체용 — 그 범위의 모든 version 의 케이스를 지운다. 범위가 사라지는 자리라 Branch 쓰기 판정 밖이다.
     * 이미 빈 범위면 no-op 이라 재실행해도 안전하다.
     */
    @Transactional
    public void deleteEvalCasesInUniverse(Long universeId) {
        if (universeId == null) return;
        List<Integer> ids = evalCaseRepository.findIdsByUniverseId(universeId);
        if (ids.isEmpty()) return;
        evalCaseVersionService.purgeRows(ids);
        evalCaseVersionService.deleteRows(ids);
    }

    /** per-test tool limit 전체 교체. null 또는 empty이면 모두 삭제. */
    private void replaceToolLimits(Integer evalCaseId, List<EvalCaseRequest.ToolLimit> limits) {
        toolLimitRepository.deleteByEvalCaseId(evalCaseId);
        if (limits == null || limits.isEmpty()) return;
        List<EvalCaseToolLimit> rows = limits.stream()
                .filter(l -> l != null && l.getToolName() != null && !l.getToolName().isBlank()
                        && l.getMaxCount() != null)
                .map(l -> EvalCaseToolLimit.builder()
                        .evalCaseId(evalCaseId)
                        .toolName(l.getToolName().trim())
                        .maxCount(l.getMaxCount())
                        .build())
                .collect(Collectors.toList());
        if (!rows.isEmpty()) toolLimitRepository.saveAll(rows);
    }

    private record RecomputeEntry(Long evalCaseId, String inputQuestion, String goldSql) {}

    private void scheduleLabelCacheRecompute(Long versionId, List<RecomputeEntry> entries) {
        if (versionId == null || entries.isEmpty()) return;
        Runnable task = () -> {
            for (RecomputeEntry e : entries) {
                try {
                    expressionEvalCaseLabelLoader.recomputeEvalCaseId(
                            versionId, e.evalCaseId(), e.inputQuestion(), e.goldSql());
                } catch (RuntimeException ex) {
                    log.warn("라벨 cache 재계산 실패 versionId={} evalCaseId={}", versionId, e.evalCaseId(), ex);
                }
            }
        };
        runAfterCommitOrNow(task);
    }

    private void scheduleLabelCacheRemove(Map<Long, Set<Long>> evalCaseIdsByVersion) {
        if (evalCaseIdsByVersion.isEmpty()) return;
        Runnable task = () -> {
            for (Map.Entry<Long, Set<Long>> e : evalCaseIdsByVersion.entrySet()) {
                try {
                    expressionEvalCaseLabelLoader.removeEvalCaseIds(e.getKey(), e.getValue());
                } catch (RuntimeException ex) {
                    log.warn("라벨 cache 정리 실패 versionId={} evalCaseIds={}", e.getKey(), e.getValue(), ex);
                }
            }
        };
        runAfterCommitOrNow(task);
    }

    // commit 전에 cache 를 만지면 rollback 시 stale 데이터가 영구화될 위험. 동기화 활성 시
    // afterCommit 으로 지연, 아니면 즉시 실행 (테스트/non-tx 호출자 대응). afterCommit 예외는 commit 호출자에게
    // 전파되어 저장된 데이터가 실패로 보이므로, cache 갱신은 best-effort 로 task 안에서 항목별로 삼킨다.
    private static void runAfterCommitOrNow(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    // 행 사유는 화면에 그대로 실린다 — 사람에게 쓴 4xx 거절만 문장 그대로, 그 밖의 예외 원문은 로그로.
    private static String rowFailureMessage(Exception e) {
        if (e instanceof BusinessException business && business.getHttpStatus().is4xxClientError()) {
            return business.getMessage();
        }
        log.warn("Eval Case 행 등록 실패", e);
        return ExceptionMessage.INTERNAL_ERROR.getMessage();
    }

    private void validateEvalCase(EvalCaseRequest tc) {
        if (tc.getInputQuestion() == null || tc.getInputQuestion().isBlank()) {
            throw new BusinessException(ExceptionMessage.EMPTY_QUESTION);
        }
        // turn-0 기대 축. 미선언(=PRODUCES_SQL)이면 gold 필수.
        OutcomeType turn0Kind = tc.effectiveOutcomeType();
        if (!turn0Kind.declarable()) {
            throw new BusinessException(ExceptionMessage.OUTCOME_TYPE_NOT_DECLARABLE);
        }
        if (tc.requiresGold() && (tc.getGoldSql() == null || tc.getGoldSql().isBlank())) {
            throw new BusinessException(ExceptionMessage.EMPTY_GOLD_SQL);
        }
        requirePositiveThresholds(tc.getMaxNl2sqlTimeMs(), tc.getMaxSqlExecTimeMs(), tc.getMaxTotalToolCalls());
        validateTrajectory(tc.getTrajectory());
        // 멀티턴: 각 후속 턴은 question 필수. goldSql 은 PRODUCES_SQL 기대 턴만 필수 — ASKS_CLARIFICATION
        // 기대 턴은 gold 가 없다(종류 축만).
        if (tc.getFollowUpTurns() != null) {
            for (FollowUpTurn turn : tc.getFollowUpTurns()) {
                if (turn == null) continue;
                if (turn.getQuestion() == null || turn.getQuestion().isBlank()) {
                    throw new BusinessException(ExceptionMessage.EMPTY_QUESTION);
                }
                OutcomeType kind = turn.effectiveOutcomeType();
                // ERROR 는 실제(actual) 전용 — 기대로 선언할 수 없다.
                if (!kind.declarable()) {
                    throw new BusinessException(ExceptionMessage.OUTCOME_TYPE_NOT_DECLARABLE);
                }
                if (turn.requiresGold() && (turn.getGoldSql() == null || turn.getGoldSql().isBlank())) {
                    throw new BusinessException(ExceptionMessage.EMPTY_GOLD_SQL);
                }
                validateTrajectory(turn.getTrajectory());
            }
        }
    }

    // null 은 "전역 따름" 이라 통과한다. 0 이하는 어떤 실행도 넘기지 못하는 한도라, 맞게 답한 결과까지 매번 시간·호출 한도
    // Fail 이 된다 — 화면 검사를 거치지 않는 길(파일 반입·API)로도 들어오지 않게 저장 경로가 막는다.
    private static void requirePositiveThresholds(Long maxNl2sqlTimeMs, Long maxSqlExecTimeMs, Integer maxTotalToolCalls) {
        if (maxNl2sqlTimeMs != null && maxNl2sqlTimeMs <= 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "maxNl2sqlTimeMs must be more than 0");
        }
        if (maxSqlExecTimeMs != null && maxSqlExecTimeMs <= 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "maxSqlExecTimeMs must be more than 0");
        }
        if (maxTotalToolCalls != null && maxTotalToolCalls <= 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "maxTotalToolCalls must be more than 0");
        }
    }

    // 같은 칸에 값과 「전역 따름」이 함께 오면 어느 쪽을 뜻했는지 모른다 — 고르지 않고 거절한다.
    private static List<String> requireResettable(EvalCasePatch patch) {
        List<String> fields = patch.getResetToGlobal() == null ? List.of() : patch.getResetToGlobal();
        EvalComparisonPatch c = patch.getComparison();
        Map<String, Object> given = new HashMap<>();
        if (c != null) {
            given.put("ignoreRowOrder", c.getIgnoreRowOrder());
            given.put("ignoreColumnOrder", c.getIgnoreColumnOrder());
            given.put("allowExtraColumn", c.getAllowExtraColumn());
            given.put("allowWiderRange", c.getAllowWiderRange());
            given.put("codeLabelEquivalent", c.getCodeLabelEquivalent());
            given.put("tolerance", c.getTolerance());
        }
        given.put("maxNl2sqlTimeMs", patch.getMaxNl2sqlTimeMs());
        given.put("maxSqlExecTimeMs", patch.getMaxSqlExecTimeMs());
        given.put("maxTotalToolCalls", patch.getMaxTotalToolCalls());
        for (String field : fields) {
            if (!GLOBAL_SCORING_FIELDS.contains(field)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "resetToGlobal takes only "
                        + String.join(", ", GLOBAL_SCORING_FIELDS) + "; got " + field);
            }
            if (given.get(field) != null) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        field + " is both given a value and put back to the global setting");
            }
        }
        return fields;
    }

    private static void followGlobal(EvalCase t, String field) {
        switch (field) {
            case "ignoreRowOrder" -> t.setIgnoreRowOrder(null);
            case "ignoreColumnOrder" -> t.setIgnoreColumnOrder(null);
            case "allowExtraColumn" -> t.setAllowExtraColumn(null);
            case "allowWiderRange" -> t.setAllowWiderRange(null);
            case "codeLabelEquivalent" -> t.setCodeLabelEquivalent(null);
            case "tolerance" -> t.setTolerance(null);
            case "maxNl2sqlTimeMs" -> t.setMaxNl2sqlTimeMs(null);
            case "maxSqlExecTimeMs" -> t.setMaxSqlExecTimeMs(null);
            case "maxTotalToolCalls" -> t.setMaxTotalToolCalls(null);
            default -> throw new IllegalArgumentException(field);
        }
    }

    /**
     * Trajectory 선언 검증 — 도구 이름이 있어야 하고, 인자 기대가 있다면 극성과 유효 alias 를 갖춰야 한다.
     * 저작 시점에 막지 않으면 판정기가 손상 항목을 조용히 스킵해 케이스가 판정을 잃고도 초록이 된다.
     * <b>기대 종류를 가리지 않는다</b> — Trajectory은 gold 가 없는 종류에서 오히려 유일한 검증 대상이다.
     */
    private void validateTrajectory(TrajectoryExpectation trajectory) {
        if (trajectory == null || trajectory.isEmpty()) return;
        for (ExpectedCall call : trajectory.expectedCallsOrEmpty()) {
            validateExpectedCall(call);
        }
        for (ExpectedCall call : trajectory.prohibitedCallsOrEmpty()) {
            validateExpectedCall(call);
        }
    }

    private void validateExpectedCall(ExpectedCall call) {
        if (call == null || call.getTool() == null || call.getTool().isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_EXPECTED_CALL);
        }
        if (call.getArguments() == null) return;
        for (ArgumentExpectation arg : call.getArguments()) {
            if (arg == null || arg.getPolarity() == null) {
                throw new BusinessException(ExceptionMessage.INVALID_EXPECTED_CALL);
            }
            List<String> aliases = arg.getAliases();
            boolean hasAlias = aliases != null
                    && aliases.stream().anyMatch(a -> a != null && !a.isBlank());
            if (!hasAlias) {
                throw new BusinessException(ExceptionMessage.INVALID_EXPECTED_CALL);
            }
        }
    }

    /**
     * followUpTurns → text_store JSON 문자열. null/빈 리스트면 null 로 저장(단일 턴). 보낼 question 이
     * 없는 턴만 제외한다 — gold 없는 SQL 턴은 대화에서 빼지 않고 저작 검증이 거절한다(채점은 "Gold SQL 없음"으로 실패).
     */
    // 후속 턴·대체 gold 도 사람이 쓴 Gold SQL 이다 — turn 0 과 같이 저장할 때 호출을 펼친다(SL-I28).
    private String serializeFollowUpTurns(GoldCallExpander expander, List<FollowUpTurn> turns) {
        if (turns == null || turns.isEmpty()) return null;
        List<FollowUpTurn> clean = turns.stream()
                .filter(t -> t != null && t.getQuestion() != null && !t.getQuestion().isBlank())
                .collect(Collectors.toList());
        if (clean.isEmpty()) return null;
        clean.forEach(t -> {
            if (t.getGoldSql() != null && !t.getGoldSql().isBlank()) {
                t.setGoldSql(expander.expand(t.getGoldSql()));
            }
        });
        try {
            return JSON.writeValueAsString(clean);
        } catch (JsonProcessingException e) {
            log.warn("followUpTurns 직렬화 실패 (단일 턴으로 저장): {}", e.getMessage());
            return null;
        }
    }

    /**
     * text_store JSON → followUpTurns. null/blank/파싱 실패 → 빈 리스트(단일 턴 취급). 저장된 그대로 돌려준다 —
     * null·빈 question 원소도 남아 index 가 저장값과 맞는다({@link #keepTurnDeclarations} 가 기댄다).
     */
    public static List<FollowUpTurn> parseFollowUpTurns(Integer evalCaseId, String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            List<FollowUpTurn> turns = JSON.readValue(json, new TypeReference<List<FollowUpTurn>>() {});
            if (turns == null) return Collections.emptyList();
            turns.stream().filter(Objects::nonNull)
                    .forEach(t -> t.setOutcomeType(OutcomeType.storedDeclaration(t.getOutcomeType())));
            return turns;
        } catch (JsonProcessingException e) {
            // 파서 메시지는 읽지 못한 토큰을 되풀이하고, 그 토큰은 질문이나 Gold SQL 의 조각일 수 있다 — 예외 종류만 남긴다.
            log.warn("followUpTurns 파싱 실패 (evalCaseId={}, 단일 턴 취급): {}", evalCaseId, e.getClass().getSimpleName());
            return Collections.emptyList();
        }
    }

    /**
     * gold 실행 좌표 확정 — 지목이 있으면 그것, 없으면 유도한다.
     *
     * <p>유도는 DB 소스가 하나인 Universe 에서만 답을 낸다. 그때는 방금 그 gold 가 겨눈 곳이 곧
     * 그것이라 유도가 정답과 같고, 여럿이면 null 로 남겨 실행 시점에 거부되게 한다 — 여기서 아무거나
     * 고르면 그 케이스는 이후로 계속 틀린 DB 를 정답으로 삼는다.
     *
     * <p>지목받은 binding 을 그대로 믿지는 않는다. 남의 Universe 의 binding 이면 이 케이스가 자기
     * 범위 밖 소스를 정답의 출처로 삼게 되고, DB 제약도 타입도 그것을 잡지 않는다. 실행 시점에도
     * 같은 검사가 있지만 여기서 막아야 저장된 값이 처음부터 성립한다.
     */
    private Long resolveGoldSourceId(Long declared, Long universeId) {
        if (declared == null) {
            return universeId == null ? null : universeService.findSoleDbBindingIdForUniverse(universeId);
        }
        if (!Objects.equals(universeId, universeService.universeIdOfBinding(declared))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "지목한 실행 좌표가 이 Eval Case 의 Universe 에 묶인 소스가 아닙니다: " + declared);
        }
        return declared;
    }

    /**
     * 새로 등록하는 대체 정답은 그 이유(어떤 정의 선택인지)와 함께만 받는다 — SQL 만 있으면 판단할 근거가 없고 실패가 묻힌다(SE-I80).
     * "새로" 는 이미 저장된 대체 정답과 SQL 로 견준다 — 이유 없이 저장된 옛 것은 그대로 두어도 된다. 판정은 quvi-data 에 있어 모든 경로
     * (화면·JSON·시트·agent 제안 수락·부분 수정·Semantic Layer 가져오기)가 같은 답을 받는다.
     */
    static void requireReasonForNewAlternatives(List<AltGoldSql> incoming, List<AltGoldSql> stored) {
        if (addsAlternativeWithoutReason(incoming, stored)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "대체 Gold 를 새로 등록하려면 이유(이 SQL 이 나타내는 정의 선택)를 함께 적어야 합니다.");
        }
    }

    static boolean addsAlternativeWithoutReason(List<AltGoldSql> incoming, List<AltGoldSql> stored) {
        if (incoming == null) return false;
        Set<String> known = stored == null ? Set.of() : stored.stream()
                .filter(a -> a != null && a.getSql() != null)
                .map(a -> a.getSql().trim())
                .collect(Collectors.toSet());
        for (AltGoldSql a : incoming) {
            if (a == null || a.getSql() == null || a.getSql().isBlank()) continue;
            boolean noReason = a.getReason() == null || a.getReason().isBlank();
            if (noReason && !known.contains(a.getSql().trim())) return true;
        }
        return false;
    }

    private List<AltGoldSql> storedAlternatives(Integer id) {
        return parseAltGoldSqls(id, textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(id),
                FIELD_ALT_GOLD_SQLS));
    }

    /**
     * altGoldSqls → text_store JSON 문자열. null/빈 리스트/전부 blank 면 null 로 저장(대체 없음).
     * blank 항목은 제외하고 원본 순서·중복은 보존한다(변형 인덱스 = 저장 순서). 새 모양
     * ({@code [{sql, reason}]})으로만 쓴다 — 읽기는 옛 모양(문자열 배열)도 받는다.
     */
    private String serializeAltGoldSqls(GoldCallExpander expander, List<AltGoldSql> altGoldSqls) {
        if (altGoldSqls == null || altGoldSqls.isEmpty()) return null;
        List<AltGoldSql> clean = altGoldSqls.stream()
                .filter(a -> a != null && a.getSql() != null && !a.getSql().isBlank())
                .map(a -> new AltGoldSql(expander.expand(a.getSql()),
                        a.getReason() == null || a.getReason().isBlank() ? null : a.getReason().trim()))
                .collect(Collectors.toList());
        if (clean.isEmpty()) return null;
        try {
            return JSON.writeValueAsString(clean);
        } catch (JsonProcessingException e) {
            log.warn("altGoldSqls 직렬화 실패 (대체 없음으로 저장): {}", e.getMessage());
            return null;
        }
    }

    /** Trajectory 기대 → text_store JSON. 선언이 비면 null 로 저장(축의 선언 부분 비활성). */
    static String serializeTrajectory(TrajectoryExpectation trajectory) {
        if (trajectory == null || trajectory.isEmpty()) return null;
        try {
            return JSON.writeValueAsString(trajectory);
        } catch (JsonProcessingException e) {
            log.warn("Trajectory 기대 직렬화 실패 (선언 없음으로 저장): {}", e.getMessage());
            return null;
        }
    }

    /** text_store JSON → Trajectory 기대. null/blank/파싱 실패 → null(선언 없음). */
    public static TrajectoryExpectation parseTrajectory(Integer evalCaseId, String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return JSON.readValue(json, TrajectoryExpectation.class);
        } catch (JsonProcessingException e) {
            log.warn("Trajectory 기대 파싱 실패 (evalCaseId={}, 선언 없음 취급): {}", evalCaseId, e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * text_store JSON → altGoldSqls. null/blank/파싱 실패 → 빈 리스트(대체 없음).
     * 두 모양을 다 읽는다 — 원소가 문자열이면 옛 모양(이유 없음), 객체면 {@code {sql, reason}}.
     */
    public static List<AltGoldSql> parseAltGoldSqls(Integer evalCaseId, String json) {
        if (json == null || json.isBlank()) return Collections.emptyList();
        try {
            JsonNode root = JSON.readTree(json);
            if (root == null || !root.isArray()) return Collections.emptyList();
            List<AltGoldSql> out = new ArrayList<>();
            for (JsonNode node : root) {
                if (node.isTextual()) {
                    out.add(new AltGoldSql(node.asText(), null));
                } else if (node.isObject()) {
                    JsonNode sql = node.get("sql");
                    JsonNode reason = node.get("reason");
                    out.add(new AltGoldSql(sql == null || sql.isNull() ? null : sql.asText(),
                            reason == null || reason.isNull() ? null : reason.asText()));
                }
            }
            return out;
        } catch (Exception e) {
            log.warn("altGoldSqls 파싱 실패 (evalCaseId={}, 대체 없음 취급): {}", evalCaseId, e.getClass().getSimpleName());
            return Collections.emptyList();
        }
    }
}
