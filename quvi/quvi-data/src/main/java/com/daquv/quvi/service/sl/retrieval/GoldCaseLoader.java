package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;

import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.QueryableTables;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;
import com.daquv.quvi.service.sl.SemanticIdentityHelper.TableIndex;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Retrieval tuning 의 입력 — versionId 의 Eval Case 들에서 gold case (자연어 질문 + 기대
 * expression/semantic table ID set) 와 retriever 가 인덱싱할 entry 리스트를 함께 만든다.
 *
 * <p>설계 의도: {@link RetrievalAutoTuner} 가 알고리즘에 집중하도록, DB 접근·dialect
 * 해소·EvalCase 파싱 같은 인프라 책임을 본 loader 가 모두 흡수한다. tune() 진입 후
 * 한 번의 {@link #load(Long)} 호출로 필요한 모든 입력 데이터를 받는다.
 *
 * <p>gold 라벨(expression 매칭 + gold SQL 의 참조 테이블)은 여기서 분석을 부르지 않고
 * {@link ExpressionEvalCaseLabelLoader} 캐시에서 가져온다 — 두 domain 이 <b>같은 batch 응답</b>을
 * 나눠 쓰므로 분석 왕복이 gold 건수에 비례하지 않는다. 여기서 해소하는 dialect 는 진단 로그
 * 전용이다 (실제 매칭에 쓰이는 dialect 는 그쪽 로더가 같은 dbConnection 으로 따로 해소한다).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GoldCaseLoader {

    private final EvalCaseRepository evalCaseRepository;
    private final TextStoreService textStoreService;
    private final SemanticExpressionRepository expressionRepository;
    private final QueryableTables queryableTables;
    private final LayerVersionRepository layerVersionRepository;
    private final UniverseService universeService;
    private final ExpressionEvalCaseLabelLoader evalCaseLabelLoader;

    /**
     * @param tableNoEvalReason   tuning 결과에 싣는 진단 — 건수 비율·내부 이름이 든다
     * @param tableNoImportReason tableCases 가 비었을 때 Eval Case 에서 Training Example 을 가져오려는 사람에게 보일 거절 —
     *                            할 일을 말한다. tableCases 가 있으면 null
     */
    public record GoldDataset(Long universeId,
                              int totalTests,
                              List<GoldCase> expressionCases,
                              List<GoldCase> tableCases,
                              List<ExpressionRetriever.Entry> expressionEntries,
                              List<TableRetriever.Entry> tableEntries,
                              String expressionNoEvalReason,
                              String tableNoEvalReason,
                              Set<String> hiddenTables,
                              List<Long> hiddenTableCases,
                              String tableNoImportReason) {

        /** 보이는 semantic column 이 없는 semantic table 이 없는 Version 의 것 */
        public GoldDataset(Long universeId, int totalTests, List<GoldCase> expressionCases, List<GoldCase> tableCases,
                           List<ExpressionRetriever.Entry> expressionEntries, List<TableRetriever.Entry> tableEntries,
                           String expressionNoEvalReason, String tableNoEvalReason) {
            this(universeId, totalTests, expressionCases, tableCases, expressionEntries, tableEntries,
                    expressionNoEvalReason, tableNoEvalReason, Set.of(), List.of(), null);
        }

        public boolean isEmpty() {
            return totalTests == 0;
        }
    }

    /** gold test 를 담는 축. dialect 처럼 접속이 필요한 것은 {@link UniverseService#dialectHintForUniverse} 가 따로 푼다. */
    public Long resolveUniverseId(Long versionId) {
        if (versionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "versionId 가 필요합니다.");
        }
        return layerVersionRepository.findById(versionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "존재하지 않는 versionId: " + versionId))
                .getUniverseId();
    }

    public GoldDataset load(Long versionId) {
        // 구간별 경과. 튜닝 잡에서 이 메서드가 가장 큰 조각인데 안이 안 보여서, 어디를 고쳐야
        // 하는지 로그로만 판별한다. 네 구간은 비용의 성격이 서로 다르다 — DB 행 수 / text_store
        // 조각 재조립 / 분석 왕복(캐시 미스 시) / expression·semantic table entry 적재.
        long t0 = System.currentTimeMillis();
        Long universeId = resolveUniverseId(versionId);
        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);
        long tTests = System.currentTimeMillis();
        QueryableTables.Split split = queryableTables.of(versionId);
        if (tests.isEmpty()) {
            log.warn("[GoldCaseLoader] no gold cases for universeId={}", universeId);
            return new GoldDataset(universeId, 0, List.of(), List.of(),
                    loadExpressionEntries(versionId), TableRetrieverLoader.entriesOf(split.queryable()), null, null,
                    split.hiddenNames(), List.of(), "이 Version 에 Eval Case 가 없습니다 — Eval Case 를 먼저 추가하세요");
        }

        List<String> evalCaseIds = tests.stream().map(t -> String.valueOf(t.getId())).toList();
        Map<String, Map<String, String>> textByEvalCaseId =
                textStoreService.readBatchMultiField(
                        TextStoreEntityType.EVAL_CASE, evalCaseIds, List.of("goldSql", "inputQuestion"));
        long tText = System.currentTimeMillis();

        // 대소문자 무시 — gold SQL 테이블명(SQL 표기 그대로)과 등록 semantic table 이름의 대소문자 차이로 매칭이 깨지지 않게.
        // 가린 semantic table 도 이름으로는 푼다 — 그래야 Gold SQL 이 그 table 을 읽는 Eval Case 를 이름 불일치가 아니라 가린
        // table 을 읽은 것으로 가려 뺀다.
        TableIndex tables = SemanticIdentityHelper.tableIndex(split.all());
        String dialect = universeService.dialectHintForUniverse(universeId);

        // expression expected set 은 ExpressionEvalCaseLabelLoader 가 batch 로 1회 계산해 cache 함
        // — autotuner 와 production retriever build 가 같은 cache 공유.
        Map<Long, Set<Long>> expectedExprByEvalCaseId = evalCaseLabelLoader.loadExpectedByEvalCaseId(versionId);
        // semantic table 쪽 재료(gold SQL 이 참조하는 테이블)도 같은 batch 응답에서 온다. ⛔ 여기서 test 당
        // analyze_sql 을 부르던 시절로 되돌리지 말 것 — gold N 건이면 분석 왕복이 N 회였고, 캐시가
        // 없어 튜닝할 때마다 매번 다시 냈다.
        Map<Long, ExpressionEvalCaseLabelLoader.GoldSqlFacts> goldFactsByEvalCaseId =
                evalCaseLabelLoader.loadGoldSqlFactsByEvalCaseId(versionId);
        // 위 두 호출은 같은 build 를 공유한다 — 이 구간이 크면 라벨 캐시가 차가웠다는 뜻이고,
        // 그때만 분석 왕복이 섞인다. 지문 캐시가 걸리면 여기가 거의 0 이어야 한다.
        long tLabels = System.currentTimeMillis();

        Classified classified = classify(tests, textByEvalCaseId, expectedExprByEvalCaseId, goldFactsByEvalCaseId, tables,
                split.hidden());
        List<GoldCase> exprCases = classified.expressionCases();
        List<GoldCase> tableCases = classified.tableCases();
        TableExtractionDiag diag = classified.tableDiag();
        InputDiag inputDiag = classified.inputDiag();

        // usable==0 이면 원인은 input 단계(DbSource 불일치 / blank text) — 두 domain 공통 사유로
        // 덮어쓴다. usable>0 이면 semantic table 은 기존 per-bucket 진단, expression 은 일반 문구(null).
        String inputReason = null;
        if (inputDiag.usable == 0) {
            inputReason = buildInputNoEvalReason(universeId, tests.size(), inputDiag);
            log.warn("[GoldCaseLoader] no usable gold cases versionId={} universe={} tests={} "
                            + "textRowsReturned={} noTextRow={} blankQuestion={} blankGoldSql={} "
                            + "sampleNoTextIds={}",
                    versionId, universeId, tests.size(), textByEvalCaseId.size(),
                    inputDiag.noTextRow, inputDiag.blankQuestion, inputDiag.blankGoldSql,
                    inputDiag.sampleNoTextIds);
        }

        String tableNoEvalReason = inputReason != null ? inputReason
                : logTableDiag(versionId, universeId, dialect, tests.size(), diag, tables.keys());
        String expressionNoEvalReason = inputReason != null ? inputReason
                : logExpressionDiag(versionId, universeId, dialect, tests.size(),
                        inputDiag.usable, exprCases.size(),
                        evalCaseLabelLoader.loadCandidateDiag(versionId));

        long tCases = System.currentTimeMillis();
        List<ExpressionRetriever.Entry> expressionEntries = loadExpressionEntries(versionId);
        List<TableRetriever.Entry> tableEntries = TableRetrieverLoader.entriesOf(split.queryable());
        long tEntries = System.currentTimeMillis();

        // ASCII 라벨 — 로그 파일이 UTF-8 이 아닌 배포가 있어 한글은 ? 로 깨진다.
        log.info("[GoldCaseLoader] versionId={} loaded in {} ms"
                        + " (evalCase {} rows {} ms · text_store {} ms · labels {} ms"
                        + " · cases {} ms · entries expr={} table={} {} ms)",
                versionId, tEntries - t0,
                tests.size(), tTests - t0, tText - tTests, tLabels - tText,
                tCases - tLabels, expressionEntries.size(), tableEntries.size(), tEntries - tCases);

        return new GoldDataset(universeId, tests.size(), exprCases, tableCases,
                expressionEntries, tableEntries,
                expressionNoEvalReason, tableNoEvalReason, split.hiddenNames(), List.copyOf(diag.hiddenTableCases),
                tableCases.isEmpty() ? buildNoImportReason(inputDiag, diag, capped(diag.sampleUnmatchedTables)) : null);
    }

    record Classified(List<GoldCase> expressionCases, List<GoldCase> tableCases,
                      InputDiag inputDiag, TableExtractionDiag tableDiag) {
    }

    static Classified classify(List<EvalCase> tests,
                               Map<String, Map<String, String>> textByEvalCaseId,
                               Map<Long, Set<Long>> expectedExprByEvalCaseId,
                               Map<Long, ExpressionEvalCaseLabelLoader.GoldSqlFacts> goldFactsByEvalCaseId,
                               TableIndex tables,
                               Set<Long> hiddenTables) {
        List<GoldCase> exprCases = new ArrayList<>();
        List<GoldCase> tableCases = new ArrayList<>();
        TableExtractionDiag diag = new TableExtractionDiag();
        InputDiag inputDiag = new InputDiag();
        for (EvalCase test : tests) {
            // 게이트 앞에서 사유를 분해 — text_store 행 자체가 없는지(DbSource 불일치 의심) /
            // 질문 blank / goldSql blank 를 구분해야 "0 evaluable" 의 진짜 원인을 알 수 있다.
            String idStr = String.valueOf(test.getId());
            if (!textByEvalCaseId.containsKey(idStr)) {
                inputDiag.noTextRow++;
                if (inputDiag.sampleNoTextIds.size() < DIAG_SAMPLE_CAP) {
                    inputDiag.sampleNoTextIds.add(idStr);
                }
                continue;
            }
            Map<String, String> tf = textByEvalCaseId.getOrDefault(idStr, Map.of());
            String question = tf.get("inputQuestion");
            String goldSql = tf.get("goldSql");
            if (question == null || question.isBlank()) { inputDiag.blankQuestion++; continue; }
            if (goldSql == null || goldSql.isBlank()) { inputDiag.blankGoldSql++; continue; }
            inputDiag.usable++;
            ExpressionEvalCaseLabelLoader.GoldSqlFacts facts =
                    goldFactsByEvalCaseId.get(Long.valueOf(test.getId()));
            Set<Long> expectedExprIds =
                    expectedExprByEvalCaseId.getOrDefault(Long.valueOf(test.getId()), Set.of());
            // 가린 table 을 읽는 Eval Case 는 expression 쪽에서도 뺀다 — 그 질문의 expected Expression 은 서빙이 내놓지
            // 않는 table 위에 있다. 아래 semantic table 쪽이 같은 Eval Case 를 hiddenTableCases 로 센다
            if (!expectedExprIds.isEmpty() && !readsHiddenTable(facts, tables, hiddenTables)) {
                exprCases.add(new GoldCase(Long.valueOf(test.getId()), question, expectedExprIds));
            }
            // semantic table 추출은 사유별로 분해해 집계 — "0 evaluable" 의 원인(분석 오류 / parse 실패 /
            // 이름 불일치)을 운영자가 알 수 있게 한다. ⛔ 한 갈래로 뭉쳐 skip 하지 말 것: 원인을 못 가른다.
            // facts==null 은 그 test 가 batch 응답에 아예 없었다는 뜻 = chunk 호출 실패.
            if (facts == null) {
                diag.analyzeError++;
                continue;
            }
            if (facts.parseError() != null) {
                diag.parseInvalid++;
                diag.sampleParseErrors.add(facts.parseError());
                continue;
            }
            if (facts.tables().isEmpty()) {
                diag.noTables++;
                continue;
            }
            Set<Long> expectedTableIds = new HashSet<>();
            for (String n : facts.tables()) {
                // 물리명이 여러 semantic table 에 걸리면(다른 소스·다른 schema 의 동명 테이블) 기대 semantic table 로 넣지 않는다 —
                // 분석은 schema 한정자를 떼고 이름만 돌려줘 어느 쪽인지 가를 근거가 없다.
                Optional<SemanticTable> table = tables.resolve(n);
                if (table.isPresent()) {
                    expectedTableIds.add(table.get().getTableId());
                } else {
                    diag.sampleUnmatchedTables.add(tables.isAmbiguous(n) ? n + "(동명 테이블 여럿)" : n);
                }
            }
            if (expectedTableIds.isEmpty()) {
                diag.nameMismatch++;
            } else if (expectedTableIds.stream().anyMatch(hiddenTables::contains)) {
                // 질의 쪽에 없는 table 을 읽는 질문은 검색도 판정도 맞힐 수 없다 — 평가에도 학습에도 넣지 않는다
                diag.hiddenTableCases.add(Long.valueOf(test.getId()));
            } else {
                tableCases.add(new GoldCase(Long.valueOf(test.getId()), question, expectedTableIds));
                diag.matched++;
            }
        }
        return new Classified(exprCases, tableCases, inputDiag, diag);
    }

    private static boolean readsHiddenTable(ExpressionEvalCaseLabelLoader.GoldSqlFacts facts, TableIndex tables,
                                            Set<Long> hiddenTables) {
        return facts != null && facts.parseError() == null && facts.tables().stream()
                .map(tables::resolve).flatMap(Optional::stream)
                .anyMatch(t -> hiddenTables.contains(t.getTableId()));
    }

    /** 게이트 앞(input 단계) 사유별 카운터. usable==0 일 때 원인 분해에 쓰인다. */
    static final class InputDiag {
        int usable;
        int noTextRow;      // evalCaseId 가 text_store 결과에 아예 없음 (연결 불일치 의심)
        int blankQuestion;  // 행은 있으나 inputQuestion 비어 있음
        int blankGoldSql;   // 행은 있으나 goldSql 비어 있음
        final List<String> sampleNoTextIds = new ArrayList<>();
    }

    /** usable==0 의 우세 사유를 짧은 한국어 문구로. 운영자가 DbSource/데이터 문제를 바로 알 수 있게. */
    static String buildInputNoEvalReason(Long universeId, int tests, InputDiag d) {
        if (d.noTextRow >= d.blankQuestion && d.noTextRow >= d.blankGoldSql && d.noTextRow > 0) {
            String sample = d.sampleNoTextIds.isEmpty() ? "" : " (예: evalCaseId " + d.sampleNoTextIds + ")";
            return "universeId=" + universeId + " 의 Eval Case " + tests
                    + "개가 text_store 에 질문/gold 행 없음 — 이 SL Version 의 연결이 gold 등록 연결과"
                    + " 다를 수 있음" + sample;
        }
        if (d.blankQuestion >= d.blankGoldSql && d.blankQuestion > 0) {
            return "질문(inputQuestion)이 비어 있는 case (" + d.blankQuestion + "/" + tests + ")";
        }
        if (d.blankGoldSql > 0) {
            return "goldSql 이 비어 있는 case (" + d.blankGoldSql + "/" + tests + ")";
        }
        return "gold SQL 에서 expected 추출 불가";
    }

    /** semantic table gold 추출의 사유별 카운터 (샘플은 cap 으로 폭주 방지). */
    static final class TableExtractionDiag {
        int matched;
        int analyzeError;
        int parseInvalid;
        int noTables;
        int nameMismatch;
        final List<Long> hiddenTableCases = new ArrayList<>();
        // analyzeError 는 batch 응답에 test 가 아예 없던 경우라 per-test 사유가 없다 (사유는
        // ExpressionEvalCaseLabelLoader 의 chunk 실패 로그에 있다). 샘플이 붙는 건 parse 실패뿐.
        final Set<String> sampleParseErrors = new LinkedHashSet<>();
        final Set<String> sampleUnmatchedTables = new LinkedHashSet<>();
    }

    private static final int DIAG_SAMPLE_CAP = 10;

    /**
     * semantic table 추출 집계를 1줄 로그로 남기고, matched==0 이면 UI 노출용 사유 문자열을 반환한다.
     * matched>0 이면 null (정상 — 일부 실패는 evaluatedCases 차이로 이미 표현됨).
     */
    private String logTableDiag(Long versionId, Long universeId, String dialect,
                                int tests, TableExtractionDiag d, Set<String> tableKeys) {
        List<String> parseErrs = capped(d.sampleParseErrors);
        List<String> unmatched = capped(d.sampleUnmatchedTables);
        List<String> registeredKeys = capped(tableKeys);
        if (d.matched == 0) {
            log.warn("[GoldCaseLoader] table gold extraction versionId={} universe={} dialect={} "
                            + "tests={} matched=0 analyzeError={} parseInvalid={} noTables={} nameMismatch={} "
                            + "hiddenTable={} sampleParseErrors={} sampleUnmatchedTables={} registeredTableKeys={}",
                    versionId, universeId, dialect, tests, d.analyzeError, d.parseInvalid,
                    d.noTables, d.nameMismatch, d.hiddenTableCases.size(), parseErrs, unmatched, registeredKeys);
        } else {
            log.info("[GoldCaseLoader] table gold extraction versionId={} universe={} tests={} "
                            + "matched={} analyzeError={} parseInvalid={} noTables={} nameMismatch={} hiddenTable={}",
                    versionId, universeId, tests, d.matched, d.analyzeError, d.parseInvalid,
                    d.noTables, d.nameMismatch, d.hiddenTableCases.size());
        }
        return d.matched == 0 ? buildNoEvalReason(d, tests, unmatched) : null;
    }

    private static List<String> capped(Set<String> values) {
        return values.stream().limit(DIAG_SAMPLE_CAP).toList();
    }

    /** expression 추출 집계를 1줄 로그로 남긴다 ({@link #logTableDiag} 와 대칭). */
    private String logExpressionDiag(Long versionId, Long universeId, String dialect,
                                     int tests, int usable, int matchedCases,
                                     Optional<ExpressionEvalCaseLabelLoader.CandidateDiag> diag) {
        if (diag.isEmpty()) {
            if (matchedCases == 0) {
                log.warn("[GoldCaseLoader] expression label build 실패 versionId={} universe={} tests={} usable={}",
                        versionId, universeId, tests, usable);
            }
        } else {
            int total = diag.get().totalCandidates();
            List<Long> skipped = diag.get().skippedExpressionIds();
            if (matchedCases > 0) {
                log.info("[GoldCaseLoader] expression gold extraction versionId={} universe={} tests={} "
                                + "usable={} matched={} candidates={} unparseableBodies={}",
                        versionId, universeId, tests, usable, matchedCases, total, skipped.size());
            } else {
                log.warn("[GoldCaseLoader] expression gold extraction versionId={} universe={} dialect={} "
                                + "tests={} usable={} matched=0 candidates={} unparseableBodies={} "
                                + "sampleSkippedExpressionIds={}",
                        versionId, universeId, dialect, tests, usable, total, skipped.size(),
                        skipped.stream().limit(DIAG_SAMPLE_CAP).toList());
            }
        }
        return expressionNoEvalReason(dialect, usable, matchedCases, diag);
    }

    /**
     * 매칭된 gold case 가 0 이면 UI 노출용 사유, 아니면 null.
     *
     * <p>매칭 0 의 사유는 두 갈래로 완전히 다르다: <b>후보가 성립하지 않았거나</b>(expr body 를
     * 분석이 파싱 못 해 후보에서 빠짐 — 그 body 는 어떤 gold 와도 매칭될 수 없다) <b>후보는
     * 멀쩡한데 gold 에 안 나타났거나</b>. 이 구분이 없던 동안 전자가 후자의 문구("gold SQL 에서
     * 추출 불가")로 덮여 운영자가 gold 데이터를 의심하게 만들었다.
     */
    static String expressionNoEvalReason(String dialect, int usable, int matchedCases,
                                         Optional<ExpressionEvalCaseLabelLoader.CandidateDiag> diag) {
        if (matchedCases > 0) return null;
        if (diag.isEmpty()) {
            return "expression 라벨 build 실패 — expression 매칭 호출 확인 "
                    + "(quvi 로그의 ExpressionEvalCaseLabelLoader)";
        }
        int total = diag.get().totalCandidates();
        List<Long> skipped = diag.get().skippedExpressionIds();
        if (total == 0) {
            return "이 SL Version 에 expression 이 없음";
        }
        String sample = skipped.isEmpty() ? ""
                : " (예: expressionId " + skipped.stream().limit(DIAG_SAMPLE_CAP).toList() + ")";
        if (skipped.size() == total) {
            return "expression body 를 파싱하지 못해 후보 전부 제외 (" + total + "/" + total
                    + ") — expr 문법 / dialect=" + dialect + " 확인" + sample;
        }
        if (!skipped.isEmpty()) {
            return "gold SQL 과 매칭된 expression 0건 — expression " + total + "개 중 " + skipped.size()
                    + "개는 body parse 실패로 후보에서 제외" + sample;
        }
        return "gold SQL 과 구조가 일치하는 expression 0건 (expression " + total + "개 · 평가 대상 gold "
                + usable + "개) — expr 본문이 gold SQL 에 그대로 쓰이지 않았을 수 있음";
    }

    /** semantic table 추출이 하나도 맞지 않은 대표 사유 — 동률이면 앞의 것이다. */
    enum TableGap { ANALYZE_ERROR, PARSE_INVALID, NAME_MISMATCH, NO_TABLES, HIDDEN_TABLE, UNKNOWN }

    static TableGap dominantGap(TableExtractionDiag d) {
        if (d.analyzeError >= d.parseInvalid && d.analyzeError >= d.noTables
                && d.analyzeError >= d.nameMismatch && d.analyzeError > 0) {
            return TableGap.ANALYZE_ERROR;
        }
        if (d.parseInvalid >= d.noTables && d.parseInvalid >= d.nameMismatch && d.parseInvalid > 0) {
            return TableGap.PARSE_INVALID;
        }
        if (d.nameMismatch >= d.noTables && d.nameMismatch > 0) {
            return TableGap.NAME_MISMATCH;
        }
        if (d.noTables > 0) {
            return TableGap.NO_TABLES;
        }
        return d.hiddenTableCases.isEmpty() ? TableGap.UNKNOWN : TableGap.HIDDEN_TABLE;
    }

    /** 가장 우세한 실패 버킷을 대표 사유로 골라 짧은 한국어 문구로 만든다. */
    static String buildNoEvalReason(TableExtractionDiag d, int tests,
                                            List<String> unmatched) {
        return switch (dominantGap(d)) {
            case ANALYZE_ERROR -> "분석 실패 (" + d.analyzeError + "/" + tests
                    + ") — quvi 로그의 ExpressionEvalCaseLabelLoader chunk 실패 항목 확인";
            case PARSE_INVALID -> "gold SQL parse 실패 — dialect 확인 (" + d.parseInvalid + "/" + tests + ")"
                    + (d.sampleParseErrors.isEmpty() ? "" : " — " + d.sampleParseErrors.iterator().next());
            case NAME_MISMATCH -> "테이블명이 등록된 Semantic Table 과 불일치 (" + d.nameMismatch + "/" + tests + ") "
                    + unmatched;
            case NO_TABLES -> "gold SQL 에서 테이블 추출 0 (" + d.noTables + "/" + tests + ")";
            case HIDDEN_TABLE -> "gold SQL 이 보이는 Semantic Column 이 없는 테이블을 읽음 ("
                    + d.hiddenTableCases.size() + "/" + tests + ")";
            case UNKNOWN -> "gold SQL 에서 expected table 추출 불가";
        };
    }

    /**
     * 가져올 Eval Case 가 하나도 없을 때 가져오려는 사람에게 보일 문장 — tuning 의 진단({@link #buildNoEvalReason})과 달리
     * 건수 비율·로그 위치 대신 고칠 자리(Eval Case 의 Gold SQL, Semantic Table)를 말한다.
     */
    static String buildNoImportReason(InputDiag in, TableExtractionDiag d, List<String> unmatched) {
        String why = in.usable == 0
                ? "질문과 Gold SQL 을 함께 가진 Eval Case 가 없습니다. Eval Case 에 질문과 Gold SQL 을 적으세요"
                : switch (dominantGap(d)) {
                    case ANALYZE_ERROR -> "Gold SQL 을 분석하지 못했습니다. 잠시 뒤 다시 가져오세요";
                    case PARSE_INVALID -> "Gold SQL 을 읽지 못했습니다. Eval Case 의 Gold SQL 이 이 Universe 의 DB 문법에 맞는지 확인하세요";
                    case NAME_MISMATCH -> "Gold SQL 이 읽은 테이블을 이 Version 의 Semantic Table 과 맞추지 못했습니다"
                            + (unmatched.isEmpty() ? "" : " (" + String.join(", ", unmatched) + ")")
                            + ". 그 테이블을 Semantic Table 로 등록하거나 Eval Case 의 Gold SQL 을 고치세요";
                    case NO_TABLES -> "Gold SQL 이 테이블을 읽지 않습니다. Eval Case 의 Gold SQL 을 고치세요";
                    case HIDDEN_TABLE -> "Gold SQL 이 읽은 Semantic Table 에 보이는 Semantic Column 이 없습니다. "
                            + "그 Semantic Table 의 Semantic Column 을 보이게 하세요";
                    case UNKNOWN -> "Gold SQL 이 읽은 테이블을 찾지 못했습니다. Eval Case 의 Gold SQL 을 확인하세요";
                };
        return "가져올 수 있는 Eval Case 가 없습니다 — " + why;
    }

    private List<ExpressionRetriever.Entry> loadExpressionEntries(Long versionId) {
        return ExpressionRetrieverLoader.entriesOf(
                expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId),
                evalCaseLabelLoader.loadCorpusByExpressionId(versionId));
    }
}
