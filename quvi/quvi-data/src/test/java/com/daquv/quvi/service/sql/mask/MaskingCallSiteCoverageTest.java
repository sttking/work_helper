package com.daquv.quvi.service.sql.mask;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;

/**
 * Purpose: property — 결과 값을 가리거나(Masking) 코드로 되돌리는(역매핑) 자리 중 목록에 없는 것 = 0, 목록에 있는데 더는
 *          부르지 않는 것 = 0.
 *
 * <p>잠그는 주장: 결과 행·답 글이 quvi 밖(사람·MCP·알림·보고서·다음 turn 의 LLM)으로 나가는 자리는 모두 알려진 자리다.
 * 새 출구가 가림을 직접 부르면 여기서 멈춘다 — 그 자리가 보는 사람을 {@link MaskingViewer} 로 정하는지, 역매핑 뒤에
 * 가리는지를 사람이 보고 사유와 함께 목록에 올린다.
 *
 * <p>이 테스트가 있는 이유는 <b>누락이 안 보이기 때문</b>이다 — 가림을 빠뜨린 출구도, 운영자 판정을 잘못 넘긴 출구도
 * 정상 응답을 낸다. 가림을 아예 부르지 않는 출구는 여기서 안 잡힌다 — 이 테스트는 바닥이지 천장이 아니다.
 *
 * Rule: DM-O1, DM-O2
 */
class MaskingCallSiteCoverageTest {

    private static final Set<Class<?>> PRIMITIVES = Set.of(
            SensitiveMasker.class, MaskedValueRegistry.class, ReverseCodeMappingApplier.class);

    /** 부르는 클래스(SimpleName) → 그 자리가 무엇인가. 사유 없는 항목은 두지 않는다. */
    private static final Map<String, String> CALL_SITES = Map.ofEntries(
            Map.entry("AccessShaper", "Masking 사전(운영자·customer·정책명)을 세우는 자리 — 가리지 않는다"),
            Map.entry("FederationQueryExecutor", "federation 결과 — 역매핑 뒤 보는 사람 사전으로 가린다"),
            Map.entry("AssemblyFunctions", "federation 적합 함수 — 일반 사용자 사전으로 가린 열(괄호 입력에서 이름을 바꾼 것 포함)을 인자에서 거절한다. 값을 가리지 않고 계산을 막는다"),
            Map.entry("FederationSqlRunner", "소스를 걸친 문장 — 역매핑"),
            Map.entry("FederationSqlStreams", "소스를 걸친 문장 — 보는 사람 사전으로 가린다"),
            Map.entry("DbBrowseService", "표 미리보기·SQL 편집기·결과 창 밖 재조회 — 보는 사람 사전(MaskingViewer)"),
            Map.entry("CodeMappingCollectionService", "Code Mapping collection 미리보기·값 화면·밖으로 나가는 RetrieveCodeMapping(MCP 데이터 표면·agent)의 수집 값 — 수집과 달리 사람에게 가는 출구라 보는 사람(MaskingViewer)의 사전으로 가린다"),
            Map.entry("ColumnProfileQueryService", "Column Profile 값 화면 — Code Mapping 수집 값과 같이 사람에게 가는 출구라 보는 사람(MaskingViewer)의 사전으로 가린다"),
            Map.entry("ColumnValueReach", "Decoding Rule 의 값을 사람의 client 로 건네기 전 — 일반 사용자 사전으로 가리는 column 이면 값을 내지 않는다. 가리지 않고 통째로 뺀다"),
            Map.entry("AgentSqlService", "질의 agent 밖 agent SQL 의 보관 결과 조립 — 역매핑 뒤 보는 사람 사전(MaskingViewer)"),
            Map.entry("Nl2sqlResultStorageService", "저장 결과 page·내려받기 — 저장 시점 판정(DM-O3), 보는 사람은 MaskingViewer"),
            Map.entry("WorkflowProfileRecorder", "Trace 의 SQL 시도 기록(sqlAttempts) — 저장할 때 그 turn 의 기록 판정으로 치환(DM-A1)"),
            Map.entry("WorkflowTraceReader", "Trace 의 실행 상태 — 읽을 때 보는 사람 값으로 치환(DM-O12)"),
            Map.entry("GenerationView", "Trace 의 LLM 입출력을 낼 때 — 보는 사람(MaskingViewer)의 값으로 치환. agent 의 Trace 읽기는 customer 값"),
            Map.entry("ReportDatasetMasker", "보고서·Data Endpoint·MCP Event — 저장 판정을 보는 사람으로"),
            Map.entry("EvalComparisonJudge", "Eval 채점 — 원본으로 판정하고 화면용 판정을 남긴다(DM-C2)"),
            Map.entry("EvalRunService", "Eval 채점 화면 — 보는 사람(MaskingViewer)의 사본(DM-O8)"),
            Map.entry("McpNotificationToolService", "SendNotification 의 제목·글·SQL — 근거 표와 같은 판정(부른 사람, MaskingViewer)으로 근거 답이 가린 값을 치환"));


    @Test
    void everyClassThatMasksOrReverseMapsIsAKnownPlace() {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi");

        Map<String, Set<String>> callers = new TreeMap<>();
        for (JavaClass c : classes) {
            for (JavaMethodCall call : c.getMethodCallsFromSelf()) {
                JavaClass owner = call.getTargetOwner();
                if (PRIMITIVES.stream().anyMatch(owner::isEquivalentTo) && !isPrimitive(c)) {
                    callers.computeIfAbsent(topLevel(c), k -> new TreeSet<>())
                            .add(owner.getSimpleName() + "#" + call.getName());
                }
            }
        }

        assertThat(callers).as("민감 값 가림·역매핑을 부르는 자리 — 새 자리면 CALL_SITES 에 사유와 함께 올린다")
                .isNotEmpty();
        Set<String> unknown = new TreeSet<>(callers.keySet());
        unknown.removeAll(CALL_SITES.keySet());
        assertThat(unknown).as("목록에 없는 자리: %s", callers).isEmpty();
        Set<String> stale = new TreeSet<>(CALL_SITES.keySet());
        stale.removeAll(callers.keySet());
        assertThat(stale).as("더는 부르지 않는 자리 — 목록에서 뺀다").isEmpty();
    }

    private static boolean isPrimitive(JavaClass c) {
        return PRIMITIVES.stream().anyMatch(p -> topLevelOf(c).isEquivalentTo(p))
                || c.getPackageName().equals(SensitiveMasker.class.getPackageName());
    }

    private static String topLevel(JavaClass c) {
        return topLevelOf(c).getSimpleName();
    }

    private static JavaClass topLevelOf(JavaClass c) {
        JavaClass cur = c;
        while (cur.getEnclosingClass().isPresent()) {
            cur = cur.getEnclosingClass().get();
        }
        return cur;
    }
}
