package com.daquv.quvi.service.sl;

import java.util.regex.Matcher;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.sql.access.AccessDenial;
import com.daquv.quvi.service.sql.access.AccessRuleSourceLocator;
import com.daquv.quvi.service.sql.access.AccessRuleSources;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.eval.EvalProfileService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sl.manifest.SemanticService;

import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.Strings;
import com.daquv.quvi.util.Utf8Text;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Access Rule(access rule) 설정 CRUD + 테스트 미리보기. 규칙 1개 = 1행이고 semantic table 당 리스트로 저장한다.
 * SL domain 이므로 quvi-data 본체에 둔다(TUI 공유 규약).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SemanticAccessRuleService {

    /** 표시 상한 — {@code matchedCount} 는 전수를 세고 {@code cases} 만 여기서 잘린다. */
    private static final int MAX_SHOW = 20;
    /**
     * {@code quvi_semantic_rls.description} 의 폭 — 넘으면 저장이 DB 에서 죽는다. 바이트인 이유는 {@link Utf8Text}
     * (Oracle 은 바이트로 잰다).
     */
    public static final int DESCRIPTION_MAX_BYTES = 500;
    /** expression·rule_condition 컬럼 폭 — Oracle 은 바이트로 센다. */
    private static final int RULE_TEXT_MAX_BYTES = 4000;

    private final SemanticAccessRuleRepository accessRuleRepository;
    private final SemanticTableRepository tableRepository;
    private final VersionWriteGuard versionWriteGuard;
    private final LayerVersionRepository versionRepository;
    private final UniverseService universeService;
    private final EvalCaseRepository evalCaseRepository;
    private final TextStoreService textStoreService;
    private final SlVersionSerializer slVersionSerializer;
    private final SqlServiceFactory sqlServiceFactory;
    private final SemanticService semanticService;
    private final ActiveMainManifestCache activeMainManifestCache;
    private final AttributeMappingService attributeMappingService;
    private final AccessRuleSourceLocator accessRuleSourceLocator;
    private final EvalProfileService evalProfileService;

    /**
     * 이 범위가 행 권한을 쓰나 — main version 의 semantic table 중 규칙을 하나라도 든 것이 있으면 참.
     *
     * <p><b>화면이 권한 안내를 띄울지 정하는 게이트다.</b> 규칙이 없는 배포에도 안내가 뜨면 아무
     * 뜻도 없는 경고가 상시로 남고, 그런 경고는 정작 규칙이 있는 배포에서도 안 읽힌다.
     *
     * <p>실행 시점 판정({@code AccessShaper} 의 manifest 검사)과 <b>같은 질문에 같은 답</b>을 주지만
     * 재료가 다르다 — 저쪽은 직렬화된 manifest, 여기는 행이다. 갈리는 경우가 하나 있다:
     * 규칙이 있어도 이번 문장이 그 semantic table 을 안 건드리면 실행에는 셰이핑이 안 걸린다. 그래서 이
     * 값으로는 <b>안내를 띄울지</b>만 정하고, <b>이번 결과가 좁혀졌는지</b>는 실행 결과의
     * {@code accessNotices} 가 답한다.
     */
    @Transactional(readOnly = true)
    public boolean hasRulesInUniverse(Long universeId) {
        if (universeId == null) {
            return false;
        }
        LayerVersion main = versionRepository.findByUniverseIdAndBranchNameAndStatus(
                universeId, LayerVersion.MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE).orElse(null);
        if (main == null) {
            return false;
        }
        List<Long> tableIds = tableRepository.findByVersionIdOrderByNameAsc(main.getVersionId())
                .stream().map(SemanticTable::getTableId).toList();
        return !tableIds.isEmpty()
                && !TableScopedQueries
                        .accessRules(accessRuleRepository, main.getVersionId(), tableIds).isEmpty();
    }

    /** semantic table 의 Access Rule 목록 조회 (없으면 빈 rules). */
    public SlAccessRuleDto getConfig(Long versionId, Long tableId) {
        List<SemanticAccessRule> rows =
                accessRuleRepository.findByVersionIdAndTableIdOrderByAccessRuleIdAsc(versionId, tableId);
        List<SlAccessRuleDto.Rule> rules = new ArrayList<>(rows.size());
        for (SemanticAccessRule r : rows) {
            rules.add(SlAccessRuleDto.Rule.builder()
                    .type(r.getRuleType() == null ? null : r.getRuleType().token())
                    .enforcement(r.getEnforcement() == null ? null : r.getEnforcement().token())
                    .expression(r.getExpression())
                    .condition(r.getCondition())
                    .description(r.getDescription())
                    .build());
        }
        return SlAccessRuleDto.builder().tableId(tableId).rules(rules).build();
    }

    /**
     * semantic table 의 Access Rule 저장(full-replace). 빈 expression 규칙은 제외하고, 모두 비면 전체 삭제.
     * 저장 전 WHERE 규칙 컬럼을 엔진 검증 — 없는 컬럼이 있으면 거부(typo 차단).
     */
    @Transactional
    public SlAccessRuleDto saveConfig(Long versionId, Long tableId, SlAccessRuleDto dto) {
        SemanticTable table = tableRepository.findById(new SemanticTable.PK(tableId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Semantic Table 을 찾을 수 없습니다: " + tableId));
        // RLS 는 version 관리 대상 — 다른 SL 편집과 동일하게 active main 직접 편집 금지.
        // 편집은 branch 에서 → merge 경로로만 (audit C1: RLS 가 version 관리에서 누락돼 있던 것 보완).
        versionWriteGuard.rejectIfNotWritable(table.getVersionId());

        List<SemanticAccessRule> entities = toEntities(table, dto);

        if (entities.isEmpty()) {
            accessRuleRepository.deleteByVersionIdAndTableId(versionId, tableId);
            activeMainManifestCache.invalidate(table.getVersionId());
            return SlAccessRuleDto.builder().tableId(tableId).rules(List.of()).build();
        }

        validateCandidate(table, toCandidateMaps(entities));

        accessRuleRepository.deleteByVersionIdAndTableId(versionId, tableId);
        accessRuleRepository.saveAll(entities);

        // 방어적 무효화 — 위 가드 때문에 여기 versionId 는 branch 것이라 캐시에 없고(active main 만 캐시)
        // 실질 no-op 이다. merge 가 새 versionId 를 만들어 캐시 키가 바뀌는 게 정상 무효화 경로다.
        activeMainManifestCache.invalidate(table.getVersionId());

        return getConfig(versionId, tableId);
    }

    /**
     * {@link #saveConfig} 가 이 규칙 목록을 거절할 까닭 — 같은 검사를 쓰기 없이 돌린다. 쓸 수 있는 version 인지는 보지 않는다.
     *
     * @return 거절 문장, 저장될 목록이면 null
     */
    @Transactional(readOnly = true)
    public String saveRejection(Long versionId, Long tableId, SlAccessRuleDto dto) {
        SemanticTable table = tableRepository.findById(new SemanticTable.PK(tableId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Semantic Table 을 찾을 수 없습니다: " + tableId));
        try {
            List<SemanticAccessRule> entities = toEntities(table, dto);
            if (!entities.isEmpty()) {
                validateCandidate(table, toCandidateMaps(entities));
            }
            return null;
        } catch (BusinessException e) {
            return e.getMessage();
        }
    }

    // 빈 expression 규칙은 버린다 — 저장도 거절 판정도 같은 목록을 본다.
    private static List<SemanticAccessRule> toEntities(SemanticTable table, SlAccessRuleDto dto) {
        List<SlAccessRuleDto.Rule> rules = (dto == null || dto.getRules() == null)
                ? List.of() : dto.getRules();
        List<SemanticAccessRule> entities = new ArrayList<>();
        for (SlAccessRuleDto.Rule r : rules) {
            String expr = Strings.stripToNull(r.getExpression());
            if (expr == null) {
                continue;
            }
            String condition = Strings.stripToNull(r.getCondition());
            requireRuleTextFits(expr, condition);
            String description = Strings.stripToNull(r.getDescription());
            LayerVersionTextLimits.requireWithinBytes(description, DESCRIPTION_MAX_BYTES, "사용자에게 보일 설명");
            entities.add(SemanticAccessRule.builder()
                    .tableId(table.getTableId())
                    .versionId(table.getVersionId())
                    .ruleType(parseRuleType(r.getType()))
                    .enforcement(AccessRuleEnforcement.parse(r.getEnforcement()))
                    .expression(expr)
                    .condition(condition)
                    .description(description)
                    .build());
        }
        return entities;
    }

    /**
     * 권한 셰이핑 미리보기 — 현재 폼값(미저장)을 {@code sqls} 에, 비어 있으면 그 테이블을 참조하는
     * gold SQL 들에 적용한 결과.
     *
     * <p>계약: 셰이핑만 한다 — SQL 을 실행하지도 저장하지도 않는다(문자열 in / 문자열 out).
     *
     * <p>반환: {@code {valid, error, invalidColumns, matchedCount, cases:[{evalCaseId, question,
     * originalSql, shapedSql, applied, rejected, reason, error, rls, appliedRules}]}} —
     * {@code cases} 의 {@code error} 는 그 한 건만 엔진 호출이 실패한 경우이고, 바깥 {@code error}
     * 는 probe 가 실패해 아무것도 셰이핑하지 못한 경우다.
     */
    public Map<String, Object> preview(Long versionId, Long tableId, List<SlAccessRuleDto.Rule> rules,
                                       List<String> sqls) {
        return preview(versionId, tableId, rules, sqls, null);
    }

    /**
     * {@code evalProfile} 은 이 version 의 Universe 에 등록된 Eval Profile 이름 — 있으면 표본마다 그 Request Attribute 로
     * 판정한다. 등록 검증(probe)은 그와 무관하게 속성 없이 한다.
     */
    public Map<String, Object> preview(Long versionId, Long tableId, List<SlAccessRuleDto.Rule> rules,
                                       List<String> sqls, String evalProfile) {
        SemanticTable table = tableRepository.findById(new SemanticTable.PK(tableId, versionId))
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Semantic Table 을 찾을 수 없습니다: " + tableId));
        String userId = AuthContext.getCurrentUserId();
        String dialect = resolveDialect(table);

        List<Map<String, Object>> candidate = toCandidateMapsFromRules(rules);

        Map<String, Object> out = new LinkedHashMap<>();
        EvalProfileService.Resolved profile;
        try {
            profile = resolveProfile(versionId, evalProfile);
        } catch (BusinessException e) {
            return invalidPreview(e.getMessage());
        }
        String denyRejection = firstRejection(candidate);
        if (denyRejection != null) {
            return invalidPreview(denyRejection);
        }
        if (candidate.isEmpty()) {
            out.put("valid", true);
            out.put("matchedCount", 0);
            out.put("cases", List.of());
            return out;
        }

        Map<String, Object> manifest = slVersionSerializer.serialize(versionId);
        injectCandidateOnly(manifest, SemanticIdentityHelper.forTable(table), candidate);

        AccessShaper client = sqlServiceFactory.createAccessShaper(
                versionId, userId, dialect, semanticService);

        // 1) 컬럼/적용 검증 — probe SQL 로 후보 규칙 유효성 확인.
        AccessRuleSources sources = ruleSources(table);
        ShapeResult probe = callApplyAccessRules(client, probeSql(table), manifest, sources, table.getUniverseSourceId());
        if (probe == null || !probe.isSuccess()) {
            return invalidPreview(shapingFailureMessage(probe));
        }
        List<String> invalid = probe.getInvalidColumns();
        if (invalid != null && !invalid.isEmpty()) {
            Map<String, Object> rejected = invalidPreview(probe.getError());
            rejected.put("invalidColumns", invalid);
            return rejected;
        }

        // 2) 셰이핑 대상 수집 — 직접 입력이 있으면 그것만, 없으면 매칭 gold. 어느 쪽이든 상위 20건.
        List<String> directSqls = nonBlank(sqls);
        List<PreviewTarget> targets = directSqls.isEmpty()
                ? goldTargets(table, versionId, MAX_SHOW) : directTargets(directSqls);

        List<Map<String, Object>> cases = new ArrayList<>();
        int appliedCount = 0;
        for (PreviewTarget t : targets) {
            if (cases.size() >= MAX_SHOW) break;
            Map<String, Object> c = shapeCase(client, manifest, t, sources, profile.attributes());
            if (Boolean.TRUE.equals(c.get("applied"))) appliedCount++;
            cases.add(c);
        }

        log.debug("[access-rule preview] tableId={} name='{}' tableName='{}' target={} matched={} shaped(top{})={} applied={}",
                tableId, table.getName(), table.getTableName(),
                directSqls.isEmpty() ? "gold" : "direct", targets.size(),
                MAX_SHOW, cases.size(), appliedCount);

        out.put("valid", true);
        if (profile.name() != null) {
            out.put("evalProfile", profile.name());
        }
        out.put("matchedCount", targets.size());
        out.put("cases", cases);
        return out;
    }

    private static Map<String, Object> invalidPreview(String error) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("valid", false);
        out.put("error", error);
        out.put("matchedCount", 0);
        out.put("cases", List.of());
        return out;
    }

    private EvalProfileService.Resolved resolveProfile(Long versionId, String evalProfile) {
        if (evalProfile == null || evalProfile.isBlank()) {
            return EvalProfileService.Resolved.NONE;
        }
        Long universeId = versionRepository.findById(versionId).map(LayerVersion::getUniverseId).orElse(null);
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이 version 의 Universe 를 찾을 수 없습니다.");
        }
        return EvalProfileService.resolve(evalProfileService.load(universeId), evalProfile);
    }

    /** 미리보기 한 건의 입력 — 표시용 번호·질문(직접 입력이면 질문 없음)과 셰이핑 대상 SQL. */
    record PreviewTarget(Integer caseNo, String question, String sql) {
    }

    /** 요청이 실어 보낸 SQL 을 순서대로. 번호는 그 목록 안의 자리(1-based). */
    private static List<PreviewTarget> directTargets(List<String> sqls) {
        List<PreviewTarget> out = new ArrayList<>(sqls.size());
        for (int i = 0; i < sqls.size(); i++) {
            out.add(new PreviewTarget(i + 1, "", sqls.get(i)));
        }
        return out;
    }

    private static List<String> nonBlank(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(values.size());
        for (String v : values) {
            String t = Strings.stripToNull(v);
            if (t != null) {
                out.add(t);
            }
        }
        return out;
    }

    /**
     * 그 테이블을 참조하는 gold SQL(테이블명 식별자 경계 pre-filter). 암호화 미리보기도 같은 표본을
     * 쓴다 — 두 화면이 다른 SQL 로 "적용됨/안 됨" 을 말하면 운영자가 어느 쪽을 믿을지 갈린다.
     *
     * <p>계약: 질문은 앞 {@code questionLimit} 건에만 채운다(나머지는 빈 문자열) — 호출자는 그만큼만 보인다.
     */
    List<PreviewTarget> goldTargets(SemanticTable table, Long versionId, int questionLimit) {
        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);
        List<String> idStrs = tests.stream().map(t -> String.valueOf(t.getId())).toList();
        Map<String, String> goldSqls = idStrs.isEmpty() ? Map.of()
                : textStoreService.readBatch(TextStoreEntityType.EVAL_CASE, idStrs, "goldSql");

        // 맞는 건수는 화면이 전수로 보이므로(matchedCount) goldSql 은 끝까지 읽어 거르고, 질문만 보이는 건에 한해 읽는다.
        List<Pattern> tablePatterns = tableMatchPatterns(table);
        List<EvalCase> matched = new ArrayList<>();
        for (EvalCase t : tests) {
            String gold = goldSqls.get(String.valueOf(t.getId()));
            if (gold == null || gold.isBlank()) continue;
            if (referencesTable(gold, tablePatterns)) {
                matched.add(t);
            }
        }
        List<String> shownIds = matched.stream().limit(questionLimit).map(t -> String.valueOf(t.getId())).toList();
        Map<String, String> questions = shownIds.isEmpty() ? Map.of()
                : textStoreService.readBatch(TextStoreEntityType.EVAL_CASE, shownIds, "inputQuestion");

        List<PreviewTarget> out = new ArrayList<>(matched.size());
        for (EvalCase t : matched) {
            String id = String.valueOf(t.getId());
            out.add(new PreviewTarget(t.getDisplayNo(), questions.getOrDefault(id, ""), goldSqls.get(id)));
        }
        return out;
    }

    /** 한 건 셰이핑 → case map. 셰이핑만 한다 — 실행하지 않으므로 행이 돌아오지 않는다. */
    private Map<String, Object> shapeCase(AccessShaper client, Map<String, Object> manifest,
                                          PreviewTarget target, AccessRuleSources sources,
                                          RequestAttributes attributes) {
        String sql = target.sql();
        ShapeResult r = attributes == null
                ? callApplyAccessRules(client, sql, manifest, sources, null)
                : callApplyAccessRulesAs(client, sql, manifest, sources, attributes);
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("evalCaseId", target.caseNo());
        c.put("question", target.question());
        c.put("originalSql", sql);
        if (r == null || !r.isSuccess()) {
            c.put("error", shapingFailureMessage(r));
            c.put("applied", false);
            c.put("rejected", false);
            c.put("shapedSql", sql);
            c.put("placeholders", List.of());
            c.put("appliedRules", List.of());
            return c;
        }
        if (r.isRejected()) {
            // mandatory 규칙 적용 불가 — 이 SQL 은 거부됨(런타임에 실행 차단). 미리보기에 사유 노출.
            c.put("applied", false);
            c.put("rejected", true);
            c.put("reason", r.getReason());
            c.put("shapedSql", sql);
            c.put("placeholders", List.of());
            c.put("appliedRules", List.of());
            return c;
        }
        c.put("applied", r.isApplied());
        c.put("rejected", false);
        c.put("shapedSql", r.getShapedSql() != null ? r.getShapedSql() : sql);
        c.put("placeholders", r.getPlaceholders());
        // 이번 셰이핑에 실제로 들어간 규칙 — diff 로는 "어느 등록 규칙에서 나왔는지"와
        // "skip 된 best-effort 가 무엇인지"를 알 수 없다.
        c.put("appliedRules", toAppliedRuleMaps(r.getAppliedRules()));
        return c;
    }

    private static List<Map<String, Object>> toAppliedRuleMaps(List<AccessShaper.AppliedRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>(rules.size());
        for (AccessShaper.AppliedRule rule : rules) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("table", rule.table());
            m.put("type", rule.type());
            m.put("expression", rule.expression());
            out.add(m);
        }
        return out;
    }

    // ===== helpers =====

    /**
     * Semantic Layer 가져오기가 들일 규칙 목록 — 화면 저장과 같은 등록 거부(AS-I21)를 건다. 아무것도 쓰지 않는다.
     *
     * @return 거부하는 이유 한 문장, 들일 수 있으면 null
     */
    public String importRejection(SemanticTable table, List<SemanticAccessRule> rules) {
        try {
            // 가져오기는 SecurityContext 없는 자리(console agent 도구 thread 등)에서도 돈다 — 신원이 없다고 규칙을 거부하지 않는다.
            validateCandidate(table, toCandidateMaps(rules), AuthContext.getCurrentUserIdOrNull());
            return null;
        } catch (BusinessException e) {
            return e.getMessage();
        }
    }

    /** 후보 규칙을 대상 semantic table 에 주입해 probe SQL 로 셰이핑 — 없는 컬럼/거부면 throw(저장 차단). */
    private void validateCandidate(SemanticTable table, List<Map<String, Object>> candidate) {
        validateCandidate(table, candidate, AuthContext.getCurrentUserId());
    }

    private void validateCandidate(SemanticTable table, List<Map<String, Object>> candidate, String userId) {
        Long versionId = table.getVersionId();
        String dialect = resolveDialect(table);
        Map<String, Object> manifest = slVersionSerializer.serialize(versionId);
        injectCandidateOnly(manifest, SemanticIdentityHelper.forTable(table), asMandatory(candidate));
        String rejection = firstRejection(candidate);
        if (rejection != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, rejection);
        }
        AccessShaper client = sqlServiceFactory.createAccessShaper(
                versionId, userId, dialect, semanticService);
        ShapeResult probe = callApplyAccessRules(client, probeSql(table), manifest, ruleSources(table),
                table.getUniverseSourceId());
        // 검증을 못 한 채로 저장되는 것을 막는다 — 조용히 통과시키지 않는다.
        if (probe == null || !probe.isSuccess()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, shapingFailureMessage(probe));
        }
        List<String> invalid = probe.getInvalidColumns();
        if (invalid != null && !invalid.isEmpty()) {
            String msg = (probe.getError() != null && !probe.getError().isBlank())
                    ? probe.getError()
                    : "Access Rule 의 행 제한에 이 Semantic Table 에 없는 컬럼이 있습니다: " + String.join(", ", invalid);
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, msg);
        }
        if (probe.isRejected()) {
            String msg = (probe.getReason() != null && !probe.getReason().isBlank())
                    ? probe.getReason() : "필수 Access Rule 을 적용할 수 없습니다.";
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, msg);
        }
    }

    /**
     * {@code deny} 규칙의 조건을 따로 본다 — probe SQL 은 이것을 검증하지 못한다.
     *
     * <p>probe 는 <b>보호될 테이블 자신</b>을 읽는 문장이라, 조건까지 판정하게 두면 같이 등록한 다른
     * 규칙의 오타가 영영 검증되지 않는다(운영자는 자기 속성으로 저장하지도 않는다). 그래서 셰이핑
     * 경로에서는 판정을 끄고, 조건이 쓸 수 있는 모양인지만 여기서 본다.
     *
     * @return 못 쓰는 이유 한 문장, 전부 쓸 수 있으면 {@code null}
     */
    private String firstRejection(List<Map<String, Object>> candidate) {
        String rejection = denyRejection(candidate);
        if (rejection == null) {
            rejection = columnConditionRejection(candidate);
        }
        return rejection != null ? rejection : listValueRejection(candidate);
    }

    /**
     * 조건이 붙은 COLUMN 규칙 — 조건은 DENY 와 같은 검증을, 막을 열은 이름만 쉼표로 적었는지를 본다.
     *
     * <p>막을 열 자리에 식·별칭·{@code {{변수}}} 가 오면 "무엇을 막는가" 가 요청마다 달라져 실행 전 판정과
     * 카탈로그 좁히기가 그 목록을 믿을 수 없다. 이름이 이 Semantic Table 의 열인지는 probe 셰이핑이 본다.
     */
    private static String columnConditionRejection(List<Map<String, Object>> candidate) {
        if (candidate == null || candidate.isEmpty()) {
            return null;
        }
        for (Map<String, Object> rule : candidate) {
            Object type = rule.get("type");
            Object condition = rule.get("condition");
            if (type == null || !AccessRuleType.COLUMN.token().equals(type.toString())
                    || condition == null || condition.toString().isBlank()) {
                continue;
            }
            String rejection = AccessDenial.rejectionOf(condition.toString(), "열 제한 규칙");
            if (rejection != null) {
                return rejection;
            }
            Object expression = rule.get("expression");
            for (String name : (expression == null ? "" : expression.toString()).split(",")) {
                if (!BARE_COLUMN.matcher(name.strip()).matches()) {
                    return "열 제한 규칙의 막을 열에는 이 Semantic Table 의 열 이름만 쉼표로 적습니다: " + expression;
                }
            }
        }
        return null;
    }

    // 한글 열 이름을 쓰는 고객 DB 가 있다 — ASCII 로 좁히지 않는다.
    private static final Pattern BARE_COLUMN = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_]*");

    /**
     * 목록값 속성이 {@code =} 자리에 놓인 규칙을 막는다 — 값이 둘이 되는 순간 SQL 이 깨진다.
     *
     * <p>등록 시점에는 그 속성이 목록인지 알 수 없는 것이 원칙이라, <b>운영자가 매핑에서 목록이라고
     * 표시해 둔 이름만</b> 본다. 표시가 없으면 여기서 아무 말도 하지 않는다 — 모르는 것을 아는 척
     * 막으면 멀쩡한 규칙이 등록되지 않는다.
     */
    private String listValueRejection(List<Map<String, Object>> candidate) {
        if (candidate == null || candidate.isEmpty()) {
            return null;
        }
        for (Map<String, Object> rule : candidate) {
            Object expression = rule.get("expression");
            if (expression == null) {
                continue;
            }
            Matcher matcher = EQUALITY_PLACEHOLDER.matcher(expression.toString());
            while (matcher.find()) {
                String name = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
                if (name != null && attributeMappingService.isList(name)) {
                    return "'" + name + "' 는 값이 여럿일 수 있는 속성이라 = 자리에 쓸 수 없습니다 — "
                            + "IN ({{" + name + "}}) 로 쓰면 값이 하나여도 여럿이어도 돕니다.";
                }
            }
        }
        return null;
    }

    /** {@code = {{x}}} · {@code {{x}} <>} 처럼 동등 비교의 한쪽이 placeholder 인 자리. */
    private static final Pattern EQUALITY_PLACEHOLDER = Pattern.compile(
            "(?:(?:=|<>|!=)\\s*\\{\\{\\s*(" + RequestAttributes.NAME + ")\\s*\\}\\})"
                    + "|(?:\\{\\{\\s*(" + RequestAttributes.NAME + ")\\s*\\}\\}\\s*(?:=|<>|!=))");

    private static String denyRejection(List<Map<String, Object>> candidate) {
        if (candidate == null || candidate.isEmpty()) {
            return null;
        }
        for (Map<String, Object> rule : candidate) {
            Object type = rule.get("type");
            if (type == null || !AccessRuleType.DENY.token().equals(type.toString())) {
                continue;
            }
            Object expression = rule.get("expression");
            String rejection = AccessDenial.rejectionOf(
                    expression == null ? null : expression.toString());
            if (rejection != null) {
                return rejection;
            }
        }
        return null;
    }

    private static String shapingFailureMessage(ShapeResult r) {
        if (r != null && r.getError() != null && !r.getError().isBlank()) {
            return "Access Rule 검증 실패: " + r.getError();
        }
        return "Access Rule 검증 실패 — 셰이핑이 결과를 내지 못했습니다.";
    }

    /**
     * 규칙 조각이 다른 DB Source 를 짚으면 그 모양이 값으로 옮겨질 수 있는지까지 본다 — 다른 소스에서 돌리지는
     * 않는다(검증이 권한 table 을 읽을 이유가 없다).
     */
    private AccessRuleSources ruleSources(SemanticTable table) {
        DbSource conn = universeService.dbConnectionForBinding(table.getUniverseSourceId()).orElse(null);
        return accessRuleSourceLocator.dryRun(conn, table.getVersionId());
    }

    // 예외 클래스명·메시지는 엔진 내부 경로를 담을 수 있어 로그에만 남기고 응답에는 고정 문구만 싣는다.
    static ShapeResult engineFailure(String sql, Exception e) {
        log.warn("[access-rule preview] access_shaping 실패 - sqlLength={}", sql != null ? sql.length() : null, e);
        return ShapeResult.failed("셰이핑 엔진 호출에 실패했습니다.");
    }

    private ShapeResult callApplyAccessRulesAs(AccessShaper client, String sql, Map<String, Object> manifest,
                                               AccessRuleSources sources, RequestAttributes attributes) {
        try {
            return client.previewAccessRulesAs(sql, manifest, sources, attributes);
        } catch (Exception e) {
            return engineFailure(sql, e);
        }
    }

    private ShapeResult callApplyAccessRules(AccessShaper client, String sql,
                                        Map<String, Object> manifest, AccessRuleSources sources, Long targetSourceId) {
        try {
            return client.previewAccessRules(sql, manifest, sources, targetSourceId);
        } catch (Exception e) {
            return engineFailure(sql, e);
        }
    }

    /** 엔티티 후보 → manifest 규칙 리스트 [{type, enforcement, expression}]. */
    private static List<Map<String, Object>> toCandidateMaps(List<SemanticAccessRule> entities) {
        List<Map<String, Object>> out = new ArrayList<>(entities.size());
        for (SemanticAccessRule e : entities) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", e.getRuleType().token());
            m.put("enforcement", e.getEnforcement().token());
            m.put("expression", e.getExpression());
            if (e.getCondition() != null) {
                m.put("condition", e.getCondition());
            }
            out.add(m);
        }
        return out;
    }

    /** 넘치는 규칙은 DB 오류가 되기 전에 어느 칸이 몇 바이트까지인지 말하고 거절한다. */
    public static void requireRuleTextFits(String expression, String condition) {
        LayerVersionTextLimits.requireWithinBytes(expression, RULE_TEXT_MAX_BYTES, "Access Rule 의 규칙 식");
        LayerVersionTextLimits.requireWithinBytes(condition, RULE_TEXT_MAX_BYTES, "Access Rule 의 적용 조건");
    }

    /**
     * DTO 규칙 → manifest 규칙 리스트(빈 expression 제외). RELATION·COLUMN enforcement 는
     * mandatory 로 정규화 — {@link SemanticAccessRule} 생성자가 저장 시 하는 보정과 같은 것을, 저장을
     * 거치지 않는 미리보기 경로에서도 한다(안 하면 화면과 실제 저장 결과가 갈린다).
     */
    private static List<Map<String, Object>> toCandidateMapsFromRules(List<SlAccessRuleDto.Rule> rules) {
        if (rules == null || rules.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>(rules.size());
        for (SlAccessRuleDto.Rule r : rules) {
            String expr = Strings.stripToNull(r.getExpression());
            if (expr == null) {
                continue;
            }
            AccessRuleType type = parseRuleType(r.getType());
            AccessRuleEnforcement enf = (type == AccessRuleType.RELATION || type == AccessRuleType.COLUMN
                    || type == AccessRuleType.DENY)
                    ? AccessRuleEnforcement.MANDATORY : AccessRuleEnforcement.parse(r.getEnforcement());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", type.token());
            m.put("enforcement", enf.token());
            m.put("expression", expr);
            String condition = type == AccessRuleType.COLUMN ? Strings.stripToNull(r.getCondition()) : null;
            if (condition != null) {
                m.put("condition", condition);
            }
            out.add(m);
        }
        return out;
    }

    /**
     * 등록 검증은 모든 규칙을 필수로 읽는다 — 셰이핑은 best-effort 규칙을 걸 수 없으면 조용히 건너뛰므로, 그대로 두면 쿼리 쪽 이름으로
     * 수식한 규칙처럼 한 번도 걸리지 않을 규칙이 저장된다. 건너뛰기(fail-open)는 실행 때의 동작이다.
     */
    private static List<Map<String, Object>> asMandatory(List<Map<String, Object>> candidate) {
        List<Map<String, Object>> out = new ArrayList<>(candidate.size());
        for (Map<String, Object> rule : candidate) {
            Map<String, Object> copy = new LinkedHashMap<>(rule);
            copy.put("enforcement", AccessRuleEnforcement.MANDATORY.token());
            out.add(copy);
        }
        return out;
    }

    /** target semantic table 에만 후보 RLS 리스트를 주입하고 나머지 semantic table 의 rls 는 제거(applied 가 곧 매칭이 되도록). */
    @SuppressWarnings("unchecked")
    private void injectCandidateOnly(Map<String, Object> manifest, String identity,
                                     List<Map<String, Object>> candidate) {
        Object tables = manifest.get("semantic_tables");
        if (!(tables instanceof List<?> semanticTableList)) return;
        for (Object mo : semanticTableList) {
            if (!(mo instanceof Map)) continue;
            Map<String, Object> m = (Map<String, Object>) mo;
            m.remove(AccessRuleType.LEGACY_MANIFEST_KEY);
            if (identity != null && identity.equals(m.get("name"))) {
                m.put(AccessRuleType.MANIFEST_KEY, candidate);
            } else {
                m.remove(AccessRuleType.MANIFEST_KEY);
            }
        }
    }

    /**
     * probe 는 등록할 Semantic Table 자신을 schema 까지 붙여 읽는다 — 같은 이름의 테이블이 다른 schema 에도 Semantic Table 로 있으면 이름만으로는
     * 어느 테이블인지 정할 수 없어 거부되고, 그 Semantic Table 에는 어떤 규칙도 저장할 수 없다.
     */
    private String probeSql(SemanticTable table) {
        if (table.getTableName() == null || table.getTableName().isBlank()) {
            return "SELECT * FROM " + SemanticIdentityHelper.forTable(table);
        }
        String qualifier = Strings.stripToNull(table.getSchemaName());
        if (qualifier == null) {
            qualifier = Strings.stripToNull(table.getDbName());
        }
        return "SELECT * FROM " + (qualifier == null ? "" : qualifier + ".") + table.getTableName();
    }

    /**
     * gold SQL 매칭용 테이블 식별자 패턴. 셰이핑이 매칭에 쓰는 토큰(semantic table name / 물리 tableName)과
     * 동일하게 잡되, <b>식별자 경계</b>로 매칭한다 — substring 매칭은 'emp_info' 가 'mis_emp_info' 의
     * 부분문자열이라 무관한 gold 를 오인하므로 whole-identifier 로 그 오탐을 제거한다.
     */
    private List<Pattern> tableMatchPatterns(SemanticTable table) {
        List<String> tokens = new ArrayList<>();
        addToken(tokens, table.getTableName());
        addToken(tokens, table.getName());
        addToken(tokens, SemanticIdentityHelper.forTable(table));
        List<Pattern> out = new ArrayList<>(tokens.size());
        for (String t : tokens) {
            out.add(Pattern.compile("(?<![\\p{L}\\p{N}_])" + Pattern.quote(t) + "(?![\\p{L}\\p{N}_])",
                    Pattern.CASE_INSENSITIVE));
        }
        return out;
    }

    private static void addToken(List<String> out, String s) {
        if (s != null && !s.isBlank()) {
            String t = s.trim();
            if (!out.contains(t)) out.add(t);
        }
    }

    private static boolean referencesTable(String sql, List<Pattern> patterns) {
        if (patterns.isEmpty()) return false;
        for (Pattern p : patterns) {
            if (p.matcher(sql).find()) return true;
        }
        return false;
    }

    /**
     * 방언은 <b>그 semantic table 이 가리키는 소스</b>에서 나온다 — version 에 단수형을 물으면 소스를 여럿 든
     * Universe 에서 답이 없고, 아무거나 고르면 다른 방언 문법으로 셰이핑된 SQL 이 저장된다.
     */
    private String resolveDialect(SemanticTable table) {
        DbSource conn = universeService.dbConnectionForBinding(table.getUniverseSourceId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Semantic Table 이 가리키는 DB Source 를 찾을 수 없습니다: tableId=" + table.getTableId()));
        return conn.resolveDialect();
    }

    private static AccessRuleType parseRuleType(String s) {
        return AccessRuleType.parse(s).orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                "알 수 없는 Access Rule 타입입니다: " + s.trim()));
    }
}
