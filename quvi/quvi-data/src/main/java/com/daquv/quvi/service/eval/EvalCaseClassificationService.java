package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.agent.NodeOverrideChoices;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.dto.eval.ClassifyAxis;
import com.daquv.quvi.dto.eval.EvalCaseClassifyResponse;
import com.daquv.quvi.dto.eval.EvalCaseClassifyResponse.EvalGroup;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticIdentityHelper.TableIndex;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.Async;
import com.daquv.quvi.util.Hashes;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import com.daquv.quvi.service.universe.UniverseService;

// SQL 분석을 타지 않는 축은 둘 — HOMOGENEOUS(Java canonicalization)와 MULTITURN(followUpTurns 파싱).
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalCaseClassificationService {

    // 왼쪽부터 한 번에 훑는다 — 단계별로 따로 치환하면 따옴표 안의 숫자·따옴표가 리터럴로 읽힌다.
    // 주석도 같은 훑기에서 잡아 지운다 — 주석 안의 따옴표가 문자열을 열면 다음 따옴표까지의 SQL 이 리터럴로 지워진다.
    // 함정: 따옴표 안의 반복은 소유 한정자(*+)다. 풀면 정규식이 글자마다 재귀해 수천 자 리터럴 하나가 StackOverflowError 를 낸다.
    // 그룹: 1 작은따옴표 문자열, 2 큰따옴표, 3 backtick·대괄호 식별자, 4 숫자, 5 주석(-- 줄 끝까지, /* */).
    private static final Pattern CANONICAL_TOKEN = Pattern.compile(
            "('(?:[^']|'')*+')"
                    + "|(\"(?:[^\"]|\"\")*+\")"
                    + "|(`(?:[^`]|``)*+`|\\[(?:[^\\]]|\\]\\])*+\\])"
                    + "|(\\b\\d+(?:\\.\\d+)?\\b)"
                    + "|(--[^\\r\\n]*|/\\*[\\s\\S]*?(?:\\*/|\\z))");
    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");
    static final String NO_SEMANTIC_TABLE_GROUP_KEY = "no-semantic-table";

    private final EvalCaseRepository evalCaseRepository;
    private final TextStoreService textStoreService;
    private final EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    private final UniverseService universeService;
    private final SemanticTableRepository semanticTableRepository;

    public EvalCaseClassifyResponse classify(Long universeId, Long versionId, ClassifyAxis axis) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "universeId가 필요합니다.");
        }
        if (versionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "versionId가 필요합니다.");
        }
        if (axis == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "axis가 필요합니다.");
        }

        ClassifyDbData dbData = loadClassifyData(universeId, versionId);

        if (dbData.tests().isEmpty()) {
            return EvalCaseClassifyResponse.builder()
                    .axis(axis)
                    .versionId(versionId)
                    .groups(List.of())
                    .evalCaseIdToGroupKey(Map.of())
                    .build();
        }

        Map<Integer, String> evalCaseIdToGroupKey = new LinkedHashMap<>();
        Map<String, String> groupLabels = new HashMap<>();

        if (axis == ClassifyAxis.PASS_LEVEL) {
            for (EvalCase test : dbData.tests()) {
                String level = EvalCrudService.passLevelOf(test.getPassLevel());
                String key = level == null ? PASS_LEVEL_UNSET : PASS_LEVEL_PREFIX + level;
                evalCaseIdToGroupKey.put(test.getId(), key);
                groupLabels.putIfAbsent(key, key);
            }
        } else if (axis == ClassifyAxis.MULTITURN) {
            // 멀티턴 여부는 followUpTurns 후속 턴 수로 결정 — 분석 불필요(즉시).
            List<String> evalCaseIdStrs = dbData.tests().stream()
                    .map(t -> String.valueOf(t.getId())).collect(Collectors.toList());
            Map<String, String> followUps = textStoreService.readBatch(
                    TextStoreEntityType.EVAL_CASE, evalCaseIdStrs, "followUpTurns");
            for (EvalCase test : dbData.tests()) {
                ClassifyOutcome outcome = classifyMultiTurn(followUps.get(String.valueOf(test.getId())));
                evalCaseIdToGroupKey.put(test.getId(), outcome.groupKey());
                groupLabels.putIfAbsent(outcome.groupKey(), outcome.label());
            }
        } else {
            Map<Integer, List<String>> analyzeTargets = collectAnalyzeTargets(dbData, axis);
            Map<Integer, List<AnalyzeSqlResult>> analyzed = analyzeAllParallel(analyzeTargets, versionId, axis);
            TableIndex semanticTables = axis == ClassifyAxis.HETEROGENEOUS
                    ? SemanticIdentityHelper.tableIndex(semanticTableRepository.findByVersionIdOrderByNameAsc(versionId))
                    : null;
            for (EvalCase test : dbData.tests()) {
                Integer evalCaseId = test.getId();
                String goldSql = dbData.goldSqls().get(String.valueOf(evalCaseId));
                ClassifyOutcome outcome = classifyOne(axis, goldSql,
                        dbData.inputQuestions().get(String.valueOf(evalCaseId)),
                        dbData.dbType(), analyzed.get(evalCaseId), semanticTables);
                evalCaseIdToGroupKey.put(evalCaseId, outcome.groupKey());
                groupLabels.putIfAbsent(outcome.groupKey(), outcome.label());
            }
        }

        Map<String, List<Integer>> grouped = new LinkedHashMap<>();
        evalCaseIdToGroupKey.forEach((id, key) ->
                grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(id));

        // 단계 축은 단계 차례로 선다 — 건수 차례면 낮음·높음이 섞여 단계를 따라 읽을 수 없다.
        Comparator<EvalGroup> order = axis == ClassifyAxis.PASS_LEVEL
                ? Comparator.comparing((EvalGroup g) -> passLevelRank(g.getGroupKey()))
                : Comparator
                        .comparing((EvalGroup g) -> EvalCaseClassifyResponse.UNCLASSIFIED_GROUP_KEY.equals(g.getGroupKey()) ? 1 : 0)
                        .thenComparing(Comparator.comparing(EvalGroup::getTestCount).reversed())
                        .thenComparing(EvalGroup::getLabel);
        List<EvalGroup> groups = grouped.entrySet().stream()
                .map(e -> EvalGroup.builder()
                        .groupKey(e.getKey())
                        .label(groupLabels.getOrDefault(e.getKey(), e.getKey()))
                        .testCount(e.getValue().size())
                        .evalCaseIds(e.getValue())
                        .build())
                .sorted(order)
                .collect(Collectors.toList());

        return EvalCaseClassifyResponse.builder()
                .axis(axis)
                .versionId(versionId)
                .groups(groups)
                .evalCaseIdToGroupKey(evalCaseIdToGroupKey)
                .build();
    }

    // preFetched 는 analyzeTargets 와 같은 순서 — 하나라도 분석 실패면 Semantic Table set 을 알 수 없어 unclassified.
    private ClassifyOutcome classifyOne(ClassifyAxis axis, String goldSql, String inputQuestion,
                                        DbType dbType, List<AnalyzeSqlResult> preFetched,
                                        TableIndex semanticTables) {
        if (axis == ClassifyAxis.HOMOGENEOUS) {
            if (goldSql == null || goldSql.isBlank()) {
                return ClassifyOutcome.unclassified();
            }
            return classifyHomogeneous(goldSql, inputQuestion, dbType);
        }
        if (preFetched == null || preFetched.isEmpty()
                || preFetched.stream().anyMatch(r -> r == null || !r.isValid())) {
            return ClassifyOutcome.unclassified();
        }
        switch (axis) {
            case HETEROGENEOUS:
                return classifyHeterogeneous(preFetched, semanticTables);
            case FEATURE_COVERAGE:
                return classifyFeatureCoverage(preFetched.get(0), dbType);
            default:
                return ClassifyOutcome.unclassified();
        }
    }

    // HETEROGENEOUS 는 케이스가 실행하는 모든 gold(turn-0 · 대체 gold · 후속 턴 gold)를 분석한다 —
    // turn-0 만 보면 후속 턴이 읽는 Semantic Table 의 편집이 이 케이스를 비켜간다. 다른 축은 turn-0 gold 만.
    private Map<Integer, List<String>> collectAnalyzeTargets(ClassifyDbData dbData, ClassifyAxis axis) {
        Map<String, String> altGolds = Map.of();
        Map<String, String> followUps = Map.of();
        if (axis == ClassifyAxis.HETEROGENEOUS) {
            List<String> evalCaseIdStrs = dbData.tests().stream()
                    .map(t -> String.valueOf(t.getId())).collect(Collectors.toList());
            altGolds = textStoreService.readBatch(TextStoreEntityType.EVAL_CASE, evalCaseIdStrs,
                    EvalCrudService.FIELD_ALT_GOLD_SQLS);
            followUps = textStoreService.readBatch(TextStoreEntityType.EVAL_CASE, evalCaseIdStrs,
                    EvalCrudService.FIELD_FOLLOW_UP_TURNS);
        }
        Map<Integer, List<String>> targets = new LinkedHashMap<>();
        for (EvalCase test : dbData.tests()) {
            String key = String.valueOf(test.getId());
            List<String> sqls = new ArrayList<>();
            addIfPresent(sqls, dbData.goldSqls().get(key));
            if (axis == ClassifyAxis.HETEROGENEOUS) {
                EvalCrudService.parseAltGoldSqls(test.getId(), altGolds.get(key))
                        .forEach(alt -> addIfPresent(sqls, alt.getSql()));
                followUpGoldSqls(followUps.get(key)).forEach(sql -> addIfPresent(sqls, sql));
            }
            targets.put(test.getId(), sqls);
        }
        return targets;
    }

    private static void addIfPresent(List<String> sqls, String sql) {
        if (sql != null && !sql.isBlank() && !sqls.contains(sql)) {
            sqls.add(sql);
        }
    }

    private static List<String> followUpGoldSqls(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            JsonNode arr = JsonMappers.DEFAULT.readTree(json);
            if (arr == null || !arr.isArray()) return List.of();
            List<String> golds = new ArrayList<>();
            for (JsonNode t : arr) {
                JsonNode g = t.get("goldSql");
                if (g != null && !g.isNull()) golds.add(g.asText());
            }
            return golds;
        } catch (Exception e) {
            return List.of();
        }
    }

    // 분석 실패는 null entry로 떨어져 caller가 unclassified 처리.
    // 공유 client 1개로 manifest DB 로드를 1회로 줄여 커넥션 풀 경합을 해소.
    private Map<Integer, List<AnalyzeSqlResult>> analyzeAllParallel(
            Map<Integer, List<String>> targets, Long versionId, ClassifyAxis axis) {
        if (axis == ClassifyAxis.HOMOGENEOUS) {
            return Map.of();
        }
        SqlAnalysisService shared = evalCaseSqlAnalyzer.createShared(versionId);
        // analyze 는 공유 dbExecutor(core=10, max=50, queue=500 → 수용 한계 ~550) 위에서
        // Async.supplyAsync 로 돈다. 테스트 전체를 한 번에 submit 하면 수용 한계를 넘는 순간
        // supplyAsync 가 동기적으로 RejectedExecutionException 을 던지고, 그 초과분이 조용히
        // unclassified("분류 실패")로 떨어진다 (테스트 수가 ~550 을 넘으면 대량 발생). Semaphore 로
        // in-flight 를 제한해 submit 거부 자체를 차단한다.
        Semaphore gate = new Semaphore(MAX_INFLIGHT_ANALYZE);
        Map<Integer, List<CompletableFuture<AnalyzeSqlResult>>> futures = new LinkedHashMap<>();
        for (Map.Entry<Integer, List<String>> target : targets.entrySet()) {
            Integer evalCaseId = target.getKey();
            List<CompletableFuture<AnalyzeSqlResult>> testFutures = new ArrayList<>();
            futures.put(evalCaseId, testFutures);
            for (String sql : target.getValue()) {
                try {
                    gate.acquire();
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    log.warn("[Classify] interrupted while throttling analyze — evalCaseId={}", evalCaseId);
                    // 분석하지 못한 gold 가 빠지면 Semantic Table set 이 줄어든다 — 실패 entry 로 채워 unclassified 로 떨군다.
                    testFutures.add(CompletableFuture.completedFuture(null));
                    break;
                }
                try {
                    testFutures.add(Async.supplyAsync(() -> shared.analyze(sql, false))
                            .handle((result, e) -> {
                                gate.release();
                                if (e != null) {
                                    log.warn("[Classify] analyze failed — evalCaseId={}, msg={}",
                                            evalCaseId, e.getMessage());
                                    return null;
                                }
                                return result;
                            }));
                } catch (Exception e) {
                    gate.release();
                    log.warn("[Classify] analyze submit failed — evalCaseId={}, msg={}",
                            evalCaseId, e.toString());
                    testFutures.add(CompletableFuture.completedFuture(null));
                }
            }
        }
        Map<Integer, List<AnalyzeSqlResult>> results = new HashMap<>(futures.size());
        for (Map.Entry<Integer, List<CompletableFuture<AnalyzeSqlResult>>> entry : futures.entrySet()) {
            List<AnalyzeSqlResult> analyzed = new ArrayList<>(entry.getValue().size());
            for (CompletableFuture<AnalyzeSqlResult> f : entry.getValue()) {
                analyzed.add(f.join());
            }
            results.put(entry.getKey(), analyzed);
        }
        return results;
    }

    // dbExecutor 수용 한계(~550) 보다 한참 작게 잡아 submit 거부를 원천 차단.
    private static final int MAX_INFLIGHT_ANALYZE = 32;

    // ── HETEROGENEOUS — Semantic Table set ───────────────────────────

    // 분석은 rewrite 없이 돌아 references 는 gold 가 쓴 이름 그대로다 — 같은 Semantic Table 을 semantic name 과
    // 물리 이름으로 쓴 두 케이스가 갈라지지 않게, cascade 와 같은 색인으로 Semantic Table 에 귀속한 뒤 key 를 만든다.
    // 어느 Semantic Table 도 아닌 이름은 Semantic Layer 편집이 닿지 않으므로 key 에서 뺀다. 여러 Semantic Table 에
    // 걸리는 이름은 어느 쪽 편집이 닿는지 정할 수 없어 unclassified — key 에 넣지 않으면 "X 없는 그룹은 영향 없음" 이 깨진다.
    // 빈 set 은 분석이 성공한 결과라 제 그룹을 갖는다 — unclassified 에 섞으면 그 그룹이 "분석 실패" 를 뜻하지 못한다.
    private ClassifyOutcome classifyHeterogeneous(List<AnalyzeSqlResult> results, TableIndex semanticTables) {
        Set<String> tables = new TreeSet<>();
        for (AnalyzeSqlResult result : results) {
            if (result.getReferences() == null) {
                continue;
            }
            for (String name : result.getReferences().tables()) {
                Optional<SemanticTable> resolved = semanticTables.resolve(name);
                if (resolved.isPresent()) {
                    tables.add(resolved.get().getName());
                } else if (semanticTables.isAmbiguous(name)) {
                    return ClassifyOutcome.unclassified();
                }
            }
        }
        if (tables.isEmpty()) {
            return new ClassifyOutcome(NO_SEMANTIC_TABLE_GROUP_KEY, "Semantic Table 없음");
        }
        String key = String.join(",", tables);
        return new ClassifyOutcome(key, key);
    }

    // ── HOMOGENEOUS — canonical SQL hash ────────────────────────

    private ClassifyOutcome classifyHomogeneous(String goldSql, String inputQuestion, DbType dbType) {
        String canonical = canonicalize(goldSql, dbType);
        if (canonical.isEmpty()) {
            return ClassifyOutcome.unclassified();
        }
        String hash = Hashes.sha256Hex(canonical);
        String label = inputQuestion != null && !inputQuestion.isBlank()
                ? abbreviate(inputQuestion) : ("cluster-" + hash.substring(0, 8));
        return new ClassifyOutcome(hash, label);
    }

    // commutative children 정렬 미적용 (AST 필요) — "where literal만 다른 쿼리"는 이 정도로 충분.
    // 큰따옴표는 MySQL 계열·BigQuery 에서만 문자열이고, ANSI·Oracle·PostgreSQL 등에서는 식별자다(한글 컬럼·테이블 이름).
    // 식별자를 지우면 다른 컬럼을 읽는 두 SQL 이 한 묶음으로 합쳐진다 — 방언을 모르면 지우지 않는다(덜 묶일 뿐 틀리게 묶지 않는다).
    // 같은 이유로 따옴표·backtick·대괄호로 감싼 식별자는 글자 그대로 둔다 — 안의 숫자·대소문자·공백도 컬럼을 가른다.
    // 대괄호는 방언과 무관하게 남기므로 배열 첨자(arr[1])도 남는다 — 덜 묶이는 쪽이다.
    static String canonicalize(String sql, DbType dbType) {
        boolean doubleQuotedIsString =
                dbType == DbType.MYSQL || dbType == DbType.MARIA || dbType == DbType.BIGQUERY;
        StringBuilder out = new StringBuilder(sql.length());
        // 주석 자리는 공백 하나로 두고 앞뒤 SQL 과 함께 정규화한다 — 주석 하나로 공백 수가 달라져 해시가 갈리지 않게.
        StringBuilder plain = new StringBuilder();
        Matcher token = CANONICAL_TOKEN.matcher(sql);
        int last = 0;
        while (token.find()) {
            plain.append(sql, last, token.start());
            last = token.end();
            if (token.group(5) != null) {
                plain.append(' ');
                continue;
            }
            out.append(normalizeOutsideQuotes(plain.toString()));
            plain.setLength(0);
            boolean identifier = token.group(3) != null || (token.group(2) != null && !doubleQuotedIsString);
            out.append(identifier ? token.group() : "?");
        }
        plain.append(sql, last, sql.length());
        out.append(normalizeOutsideQuotes(plain.toString()));
        return out.toString().trim();
    }

    private static String normalizeOutsideQuotes(String part) {
        return WHITESPACE_RUN.matcher(part.toLowerCase(Locale.ROOT)).replaceAll(" ");
    }

    // ── 기능 커버리지 — used features 정렬 set ───────────

    private ClassifyOutcome classifyFeatureCoverage(AnalyzeSqlResult result, DbType dbType) {
        Set<String> tables = extractTables(result, dbType);
        Map<String, Boolean> features = result.getFeatures();
        TreeSet<String> tags = new TreeSet<>();
        if (tables.size() <= 1) {
            tags.add("single-table");
        } else {
            tags.add("join");
        }
        if (Boolean.TRUE.equals(features.get("has_subquery"))) tags.add("subquery");
        if (Boolean.TRUE.equals(features.get("has_window_function"))) tags.add("window");
        if (Boolean.TRUE.equals(features.get("has_cte"))) tags.add("cte");
        if (Boolean.TRUE.equals(features.get("has_union"))) tags.add("union");
        String key = String.join(",", tags);
        return new ClassifyOutcome(key, key);
    }

    // ── 멀티턴 — followUpTurns 후속 턴 수 ─────────────────

    /**
     * 멀티턴 그룹핑. 후속 턴이 없으면 "단일턴", 있으면 후속 턴 수별로 그룹(총 턴 수 = 후속+1).
     * 분석 없이 text_store followUpTurns JSON 만 파싱 — HOMOGENEOUS 처럼 즉시.
     */
    static final String PASS_LEVEL_PREFIX = "level-";
    static final String PASS_LEVEL_UNSET = "level-unset";

    private static int passLevelRank(String key) {
        int i = NodeOverrideChoices.EFFORT_PRESETS.indexOf(key.startsWith(PASS_LEVEL_PREFIX)
                ? key.substring(PASS_LEVEL_PREFIX.length()) : key);
        return i < 0 ? Integer.MAX_VALUE : i;
    }

    private ClassifyOutcome classifyMultiTurn(String followUpTurnsJson) {
        int followUps = countFollowUpTurns(followUpTurnsJson);
        if (followUps <= 0) {
            return new ClassifyOutcome("single-turn", "단일턴");
        }
        return new ClassifyOutcome("multiturn-" + followUps, "멀티턴(" + (followUps + 1) + "턴)");
    }

    /**
     * followUpTurns JSON 배열의 턴 수 — 세션을 모는 쪽({@code EvalComparisonService#compareEvalCaseAs})과 같은 규칙으로
     * question 이 채워진 턴을 센다. gold 가 빈 SQL 기대 턴도 한 턴이다: 실행은 그 턴을 같은 세션의 턴으로 몰고 gold 가 없다는
     * 사유로 실패시키므로, 세지 않으면 그 케이스가 멀티턴 축에서 단일턴으로 보여 찾을 수 없다. null/blank/파싱실패 → 0.
     */
    private static int countFollowUpTurns(String json) {
        if (json == null || json.isBlank()) return 0;
        try {
            JsonNode arr = JsonMappers.DEFAULT.readTree(json);
            if (arr == null || !arr.isArray()) return 0;
            int count = 0;
            for (JsonNode t : arr) {
                JsonNode q = t.get("question");
                if (q == null || q.isNull() || q.asText().isBlank()) continue;
                count++;
            }
            return count;
        } catch (Exception e) {
            return 0;
        }
    }

    // ── helpers ──────────────────────────────────────────

    private static Set<String> extractTables(AnalyzeSqlResult result, DbType dbType) {
        if (result.getReferences() == null) {
            return new TreeSet<>();
        }
        TreeSet<String> tables = new TreeSet<>();
        for (String name : result.getReferences().tables()) {
            tables.add(foldIdentifier(name, dbType));
        }
        return tables;
    }

    // BigQuery는 identifier case-sensitive라 원본 보존, 나머지는 lowercase로 fold.
    private static String foldIdentifier(String name, DbType dbType) {
        if (dbType == DbType.BIGQUERY) {
            return name;
        }
        return name.toLowerCase(Locale.ROOT);
    }

    private static String abbreviate(String s) {
        if (s == null) return "";
        String trimmed = s.strip();
        return trimmed.length() <= 60 ? trimmed : trimmed.substring(0, 57) + "…";
    }

    private ClassifyDbData loadClassifyData(Long universeId, Long versionId) {
        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);
        // dialect 는 소스에 달렸다 — 기본 소스에서 풀고, DB 소스가 아예 없으면 null 로 degrade 해
        // analyzer 가 dialect 없이 파싱한다(분류가 거칠어질 뿐 실패하지 않는다). 소스가 여럿이라고
        // null 로 떨어뜨리면 다중 소스 범위의 분류만 조용히 거칠어진다.
        DbType dbType = universeService.defaultDbConnectionForUniverse(universeId)
                .map(DbSource::getDbType)
                .orElse(null);
        if (tests.isEmpty()) {
            return new ClassifyDbData(tests, dbType, Map.of(), Map.of());
        }
        List<String> evalCaseIdStrs = tests.stream()
                .map(t -> String.valueOf(t.getId()))
                .collect(Collectors.toList());
        Map<String, String> goldSqls = textStoreService.readBatch(TextStoreEntityType.EVAL_CASE, evalCaseIdStrs, "goldSql");
        Map<String, String> inputQuestions = textStoreService.readBatch(
                TextStoreEntityType.EVAL_CASE, evalCaseIdStrs, "inputQuestion");
        return new ClassifyDbData(tests, dbType, goldSqls, inputQuestions);
    }

    private record ClassifyDbData(List<EvalCase> tests, DbType dbType,
                                  Map<String, String> goldSqls, Map<String, String> inputQuestions) {}

    private record ClassifyOutcome(String groupKey, String label) {
        static ClassifyOutcome unclassified() {
            return new ClassifyOutcome(
                    EvalCaseClassifyResponse.UNCLASSIFIED_GROUP_KEY, "분류 실패");
        }
    }
}
