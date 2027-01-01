package com.daquv.quvi.service.eval;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.dto.eval.EvalComparisonOptions;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.EvalRunConditionDto;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.federation.LoadName;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 밖의 agent 가 스스로 도는 Eval Run — 서버는 질문을 내주고, 케이스마다 낸 SQL 을 Gold 와 결정적으로 채점해 기록한다. Gold 와 판정
 * 근거는 이 서비스 밖으로 나가지 않는다(내는 쪽은 호출자가 split 에 따라 고른다).
 *
 * <p>run 은 {@code EvalRun} 행 하나이고 실행 방식은 run 조건의 {@code mode} 가 {@link EvalRunConditionDto#MODE_AGENT_DRIVEN} 인 것으로
 * 가른다. 대상 케이스 목록은 run 의 text_store 칸({@link #FIELD_EVAL_CASES})에 산다.
 *
 * <p>⛔ {@code @Transactional} 을 붙이지 않는다 — {@link EvalRunService#updateResultById} 의 행·text_store 독립 커밋이 바깥 트랜잭션
 * 부재를 전제한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentDrivenEvalRunService {

    /** 대상 케이스 목록 — [{id, no, split}]. 케이스 수만큼 자라 행의 칸이 아니라 text_store 다. */
    public static final String FIELD_EVAL_CASES = "eval_cases";

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final EvalRunService evalRunService;
    private final EvalRunRepository evalRunRepository;
    private final EvalCaseRepository evalCaseRepository;
    private final TextStoreService textStoreService;
    private final EvalProfileService evalProfileService;
    private final SettingService settingService;
    private final EvalComparisonService evalComparisonService;
    private final RunSettingsSnapshotService runSettingsSnapshotService;
    private final SqlSourceRouter sourceRouter;

    /** 거절 — 문장은 부른 agent 에게 그대로 간다. 아무것도 쓰지 않았다. */
    public static final class Refused extends RuntimeException {
        public Refused(String message) {
            super(message);
        }
    }

    /** 실행 방식의 조건 — 이름·version 은 MCP client 의 자기 소개, 모델·effort 는 client 가 밝힌 값. 모두 null 일 수 있다. */
    public record Client(String name, String version, String model, String effort) {
    }

    public enum SplitFilter { ALL, TRAIN, HELD_OUT }

    public record Case(int evalCaseId, String question, EvalSplit split) {
    }

    public record NotEligible(int evalCaseId, String reason) {
    }

    public record Started(Long runId, Long versionId, List<Case> cases, List<Integer> notFound,
                          List<NotEligible> notEligible) {
    }

    /** @param resultId 저장한 결과 행 — 저장하지 못했으면 null */
    public record Submitted(Long resultId, int evalCaseId, EvalSplit split, int remaining, boolean finished) {
    }

    public record Target(Integer id, int no, EvalSplit split) {
    }

    /**
     * 이 Universe 의 지금 main, 또는 고른 Branch 의 지금 Version 에서 Eval Run 을 연다. 케이스는 그 Version 의 것이고 번호 순이다.
     *
     * @param branchVersionId 읽을 수 있는지 부른 쪽이 이미 잰 Branch 의 versionId — null 이면 main
     * @param versionName     거절 문장에 쓰는 그 Version 의 이름
     * @param evalCaseIds         고른 번호 — null·빈 목록이면 전부
     * @throws Refused 남는 케이스가 없거나 케이스가 가리킨 Eval Profile 이 없을 때 — run 을 만들기 전이다
     */
    public Started start(String userId, Long universeId, Long branchVersionId, String versionName,
                         List<Integer> evalCaseIds, SplitFilter split, Client client) {
        Long versionId = evalRunService.runVersionOf(universeId, branchVersionId);
        if (versionId == null) {
            throw new Refused("This Universe has no main Version, so there are no Eval Cases to run.");
        }
        List<EvalCase> all = new ArrayList<>(evalCaseRepository.findByVersionIdWithToolLimits(versionId));
        all.sort(Comparator.comparing(EvalCase::getDisplayNo, Comparator.nullsLast(Comparator.naturalOrder())));
        List<Integer> notFound = new ArrayList<>();
        List<EvalCase> chosen = choose(all, evalCaseIds, notFound);
        if (chosen.isEmpty()) {
            throw new Refused(evalCaseIds == null || evalCaseIds.isEmpty()
                    ? versionName + " has no Eval Cases to run."
                    : "None of evalCaseIds is an Eval Case on " + versionName + ": " + notFound + ". " + versionName
                            + " has " + all.size() + " Eval Cases, numbered 1 to " + all.size() + ".");
        }

        List<String> ids = chosen.stream().map(t -> String.valueOf(t.getId())).toList();
        Map<String, String> questions = textStoreService.readBatch(TextStoreEntityType.EVAL_CASE, ids,
                EvalCrudService.FIELD_INPUT_QUESTION);
        Map<String, String> followUps = textStoreService.readBatch(TextStoreEntityType.EVAL_CASE, ids,
                EvalCrudService.FIELD_FOLLOW_UP_TURNS);
        List<EvalCase> eligible = new ArrayList<>();
        List<NotEligible> notEligible = new ArrayList<>();
        for (EvalCase t : chosen) {
            EvalSplit s = EvalSplit.of(t.getEvalSplit(), t.getCaseKey());
            if (!split.equals(SplitFilter.ALL) && !(split == SplitFilter.TRAIN ? s == EvalSplit.TRAIN
                    : s == EvalSplit.HELD_OUT)) {
                continue;
            }
            String reason = ineligibility(t, followUps.get(String.valueOf(t.getId())));
            if (reason != null) {
                notEligible.add(new NotEligible(t.getDisplayNo(), reason));
            } else {
                eligible.add(t);
            }
        }
        if (eligible.isEmpty()) {
            throw new Refused("No case is left to run: " + (notEligible.isEmpty()
                    ? "none of the chosen cases is in the " + (split == SplitFilter.TRAIN ? "train" : "heldOut")
                            + " split."
                    : "every chosen case needs more than one submitted SQL (" + notEligible.size() + " cases)."));
        }

        // 가리킨 Eval Profile 이 없으면 run 을 만들기 전에 거절한다 — 절반만 돈 run 이 이력에 남지 않게.
        List<EvalProfileService.Resolved> profiles = resolveProfiles(universeId, eligible);
        Setting setting = settingService.loadSetting(userId, versionId);
        EvalComparisonOptions options = optionsOf(versionId, setting);
        Map<String, Object> snapshot = runConditionSnapshot(universeId, options, profiles);
        Map<String, Object> clientMap = new LinkedHashMap<>();
        clientMap.put("name", client == null ? null : client.name());
        clientMap.put("version", client == null ? null : client.version());
        clientMap.put("model", client == null ? null : client.model());
        clientMap.put("effort", client == null ? null : client.effort());
        snapshot.put("client", clientMap);

        String label = "Eval" + (client != null && client.name() != null ? " · " + client.name() : "")
                + (branchVersionId != null ? " · " + versionName : "");
        EvalRun run = evalRunService.startRun(userId, universeId, versionId, label, eligible.size(), snapshot, null);
        List<Map<String, Object>> targets = new ArrayList<>();
        List<Case> cases = new ArrayList<>();
        for (EvalCase t : eligible) {
            EvalSplit s = EvalSplit.of(t.getEvalSplit(), t.getCaseKey());
            Map<String, Object> target = new LinkedHashMap<>();
            target.put("id", t.getId());
            target.put("no", t.getDisplayNo());
            target.put("split", s.name());
            targets.add(target);
            cases.add(new Case(t.getDisplayNo(), questions.get(String.valueOf(t.getId())), s));
        }
        try {
            textStoreService.write(TextStoreEntityType.EVAL_RUN, String.valueOf(run.getId()), FIELD_EVAL_CASES,
                    MAPPER.writeValueAsString(targets));
        } catch (Exception e) {
            // 대상 목록 없이는 어느 답도 받을 수 없다 — 열린 채로 두지 않는다.
            evalRunService.markError(run.getId());
            throw new IllegalStateException("Eval Run 대상 목록 저장 실패: runId=" + run.getId(), e);
        }
        evalRunService.markAnswerable(run.getId());
        runSettingsSnapshotService.capture(run);
        return new Started(run.getId(), versionId, cases, notFound, notEligible);
    }

    /**
     * 케이스 하나의 답을 채점해 기록한다. 이 판정으로 모든 케이스에 판정이 있게 되면 run 을 마감한다.
     *
     * @param sql null·빈 문장 = agent 가 SQL 을 내지 않았다 — Fail 로 기록한다
     * @throws Refused run·케이스·부른 사람이 맞지 않거나, SQL 이 적재 표를 읽거나, 그 케이스에 이미 답이 있을 때 — 아무것도 쓰지 않았다
     */
    public Submitted submit(String userId, Long universeId, Long runId, int evalCaseId, String sql, Long inputTokens,
                            Long outputTokens, Long elapsedMs) {
        EvalRun run = evalRunRepository.findById(runId).orElse(null);
        if (run == null || !Objects.equals(run.getUniverseId(), universeId)) {
            throw new Refused("Run " + runId + " is not an Eval Run of this Universe.");
        }
        EvalRunConditionDto conditions = evalRunService.readRunConditions(List.of(runId)).get(runId);
        if (conditions == null || !conditions.agentDriven()) {
            throw new Refused("Run " + runId + " was run by the server, not by an agent; only a run StartEvalRun "
                    + "opened takes answers.");
        }
        if (!Objects.equals(run.getTriggeredBy(), userId)) {
            throw new Refused("Only the person who started run " + runId + " submits its answers.");
        }
        if (run.getStatus() != EvalRunStatus.RUNNING) {
            throw new Refused("Run " + runId + " is " + run.getStatus() + " and takes no more answers; open a new "
                    + "run with StartEvalRun.");
        }
        List<Target> targets = targetsOf(runId);
        Target target = targets.stream().filter(t -> t.no() == evalCaseId).findFirst().orElse(null);
        if (target == null) {
            throw new Refused("Eval Case #" + evalCaseId + " is not in run " + runId + "; answer only the cases "
                    + "StartEvalRun returned.");
        }
        // 맡기 전에 본다 — 맡은 뒤에 거절하면 문장의 꼴만 고치면 되는 답이 그 케이스의 하나뿐인 답을 써 버린다.
        Set<String> loaded = loadedTablesRead(run.getVersionId(), sql);
        if (!loaded.isEmpty()) {
            throw new Refused("The SQL reads " + String.join(", ", loaded) + ", which the answering agent stored with "
                    + "ExecuteSql load=true — stored tables do not exist where the answer is judged. Nothing was "
                    + "recorded: submit one statement that defines each stored "
                    + "table as a CTE of the same name, its body the SELECT that was stored, followed by the final "
                    + "SELECT.");
        }
        // 맡기는 run 행의 잠금 아래 커밋된다 — 인스턴스가 여럿이어도 한 케이스에 답은 하나다. 채점은 그 밖에서 한다.
        EvalRunService.AnswerClaim claim = evalRunService.claimAnswer(runId, target.id());
        if (claim.outcome() == EvalRunService.Claim.ALREADY_ANSWERED) {
            throw new Refused("Eval Case #" + evalCaseId + " already has an answer in run " + runId
                    + "; a case takes one answer per run. To answer again, open a new run with StartEvalRun.");
        }
        if (claim.outcome() == EvalRunService.Claim.NOT_RUNNING) {
            throw new Refused("Run " + runId + " takes no more answers; open a new run with StartEvalRun.");
        }
        EvalCase test = evalCaseRepository.findByIdWithToolLimits(target.id()).orElse(null);
        String question = textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(target.id()),
                EvalCrudService.FIELD_INPUT_QUESTION);
        EvalComparisonResult r = test == null
                ? failed("Eval Case #" + evalCaseId + " was deleted after the run started, so it was not judged.", sql)
                : grade(userId, universeId, run.getVersionId(), test, sql, elapsedMs);
        r.setInputTokens(inputTokens);
        r.setOutputTokens(outputTokens);
        evalRunService.updateResultById(claim.resultId(), question, r);
        // 맡은 순서와 채점이 끝나는 순서는 다르다 — 맡을 때 센 수로 거르면 마지막에 맡은 답이 먼저 채점된 run 을 아무도 마감하지 않는다.
        boolean finished = evalRunService.finishWhenEveryAnswerIsJudged(runId, targets.size());
        int remaining = finished ? 0 : (int) Math.max(0, targets.size() - claim.claimed());
        if (finished) {
            cleanUpOldRuns(universeId);
        }
        return new Submitted(claim.resultId(), evalCaseId, target.split(), remaining, finished);
    }

    // 표 자리의 이름만 본다 — 같은 꼴의 열 이름·별칭까지 잡으면 정상 답을 낼 길이 없어진다. 조립 문장은 substrate 방언이므로 그
    // 방언으로 읽지 못한 문장은 막지 않고 채점에 맡긴다.
    private Set<String> loadedTablesRead(Long versionId, String sql) {
        if (sql == null || !sql.toLowerCase(Locale.ROOT).contains(LoadName.PREFIX)) {
            return Set.of();
        }
        List<String> tables;
        try {
            Dialect substrate = Dialect.of("duckdb");
            tables = SqlReferences.extract(SqlAst.parseOne(sql, substrate), substrate, null).tables();
        } catch (RuntimeException e) {
            return Set.of();
        }
        // 적재 이름의 꼴이어도 그 run 의 Version 의 semantic table 이름이면 적재 표가 아니다.
        Set<String> semanticNames = new LinkedHashSet<>();
        sourceRouter.reservedNames(versionId).forEach(n -> semanticNames.add(n.toLowerCase(Locale.ROOT)));
        Set<String> out = new LinkedHashSet<>();
        for (String table : tables) {
            if (LoadName.looksLoaded(table) && !semanticNames.contains(table.toLowerCase(Locale.ROOT))) {
                out.add(table);
            }
        }
        return out;
    }

    // 끝난 run 이 쌓이는 곳이 여기라 보존 정리도 여기서 부른다. 정리가 실패해도 이미 기록한 답과 마감은 그대로여야 한다.
    private void cleanUpOldRuns(Long universeId) {
        try {
            evalRunService.retentionCleanup(settingService.loadSettingOfUniverse(universeId), universeId);
        } catch (RuntimeException e) {
            log.warn("eval run retention 정리 실패 (universeId={}): {}", universeId, e.getMessage(), e);
        }
    }

    /** 이 run 이 밖의 agent 가 도는 Eval Run 이면 그 대상, 아니면 빈 목록. */
    public List<Target> targetsOf(Long runId) {
        String json = textStoreService.read(TextStoreEntityType.EVAL_RUN, String.valueOf(runId), FIELD_EVAL_CASES);
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Map<String, Object>> raw = MAPPER.readValue(json, new TypeReference<>() {});
            List<Target> out = new ArrayList<>();
            for (Map<String, Object> m : raw) {
                out.add(new Target(((Number) m.get("id")).intValue(), ((Number) m.get("no")).intValue(),
                        EvalSplit.valueOf(String.valueOf(m.get("split")))));
            }
            return out;
        } catch (Exception e) {
            log.warn("Eval Run 대상 목록을 읽지 못함 (runId={}): {}", runId, e.toString());
            return List.of();
        }
    }

    private EvalComparisonResult grade(String userId, Long universeId, Long versionId, EvalCase test, String sql,
                                       Long elapsedMs) {
        EvalProfileService.Resolved profile;
        try {
            profile = EvalProfileService.resolve(evalProfileService.load(universeId), test.getEvalProfile());
        } catch (BusinessException missing) {
            return failed("Eval Case #" + test.getDisplayNo() + " names an Eval Profile that no longer exists, so it "
                    + "was not judged.", sql);
        }
        Setting setting = settingService.loadSetting(userId, versionId);
        EvalComparisonOptions options = optionsOf(versionId, setting).toBuilder()
                .requestAttributes(profile.attributes())
                .build();
        EvalComparisonResult r = evalComparisonService.compareSubmittedSql(test, userId, options, sql, elapsedMs);
        r.setEvalProfile(profile.name());
        return r;
    }

    private static EvalComparisonResult failed(String reason, String sql) {
        return EvalComparisonResult.builder()
                .errorMessage(reason)
                .predSql(sql)
                .resultPassed(false)
                .resultFailReason(reason)
                .resultVerdict(Verdict.FAIL)
                .overallPassed(false)
                .build();
    }

    // 채점 기준은 그 run 의 version 의 값이다 — 서버가 도는 run 과 같은 자리에서 읽는다.
    private static EvalComparisonOptions optionsOf(Long versionId, Setting setting) {
        return EvalComparisonOptions.builder()
                .versionId(versionId)
                .globalEvalSettings(GlobalEvalSettingsService.buildGlobalEvalSettings(setting))
                .globalMaxNl2sqlTimeMs(setting.getEvalGlobalMaxNl2sqlTimeMs())
                .globalMaxSqlExecTimeMs(setting.getEvalGlobalMaxSqlExecTimeMs())
                .globalMaxTotalToolCalls(setting.getEvalGlobalMaxTotalToolCalls())
                .build();
    }

    private static List<EvalCase> choose(List<EvalCase> all, List<Integer> evalCaseIds, List<Integer> notFound) {
        if (evalCaseIds == null || evalCaseIds.isEmpty()) {
            return all;
        }
        Map<Integer, EvalCase> byNo = new HashMap<>();
        all.forEach(t -> byNo.put(t.getDisplayNo(), t));
        Set<Integer> seen = new LinkedHashSet<>();
        List<EvalCase> chosen = new ArrayList<>();
        for (Integer no : evalCaseIds) {
            if (no == null || !seen.add(no)) continue;
            EvalCase t = byNo.get(no);
            if (t == null) {
                notFound.add(no);
            } else {
                chosen.add(t);
            }
        }
        chosen.sort(Comparator.comparing(EvalCase::getDisplayNo));
        return chosen;
    }

    /** 답할 SQL 하나로 판정할 수 없는 케이스의 사유. 판정할 수 있으면 null. */
    private static String ineligibility(EvalCase t, String followUpsJson) {
        boolean multiTurn = EvalCrudService.parseFollowUpTurns(t.getId(), followUpsJson).stream()
                .anyMatch(turn -> turn != null && turn.getQuestion() != null && !turn.getQuestion().isBlank());
        if (multiTurn) {
            return "multi-turn: it asks follow-up questions after the first answer, which one submitted SQL "
                    + "cannot answer";
        }
        OutcomeType kind = EvalCrudService.parseOutcomeType(t.getId(), t.getTurn0OutcomeType());
        if (kind != null && kind != OutcomeType.PRODUCES_SQL) {
            return "its question expects " + kind + " rather than a data answer";
        }
        return null;
    }

    private List<EvalProfileService.Resolved> resolveProfiles(Long universeId, List<EvalCase> tests) {
        List<EvalProfileService.Resolved> out = new ArrayList<>();
        Map<String, RequestAttributes> profiles = null;
        for (EvalCase t : tests) {
            if (t.getEvalProfile() == null || t.getEvalProfile().isBlank()) continue;
            if (profiles == null) profiles = evalProfileService.load(universeId);
            try {
                out.add(EvalProfileService.resolve(profiles, t.getEvalProfile()));
            } catch (BusinessException missing) {
                throw new Refused("Eval Case #" + t.getDisplayNo() + " names an Eval Profile that does not exist ("
                        + t.getEvalProfile() + "); a person fixes the case or the Profile before it can run.");
            }
        }
        return out;
    }

    /**
     * run 과 함께 영속되는 실행 조건. 이 run 의 답은 서버의 모델이 내지 않으므로 모델은 싣지 않고, 어느 client 가 답했는지는 호출부가
     * {@code client} 로 더한다.
     */
    private static Map<String, Object> runConditionSnapshot(Long universeId, EvalComparisonOptions options,
                                                             Collection<EvalProfileService.Resolved> profiles) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("globalEvalSettings", options.getGlobalEvalSettings());
        snapshot.put("globalMaxNl2sqlTimeMs", options.getGlobalMaxNl2sqlTimeMs());
        snapshot.put("globalMaxSqlExecTimeMs", options.getGlobalMaxSqlExecTimeMs());
        snapshot.put("globalMaxTotalToolCalls", options.getGlobalMaxTotalToolCalls());
        snapshot.put("universeId", universeId);
        snapshot.put("mode", EvalRunConditionDto.MODE_AGENT_DRIVEN);
        // 이름만 남긴다 — 값은 Profile 에만 있다. 지난 run 이 누구의 시야로 채점됐는지는 읽혀야 한다.
        List<String> profileNames = profiles == null ? List.of() : profiles.stream()
                .map(EvalProfileService.Resolved::name)
                .filter(Objects::nonNull)
                .distinct().sorted().toList();
        if (!profileNames.isEmpty()) {
            snapshot.put("evalProfiles", profileNames);
        }
        return snapshot;
    }
}
