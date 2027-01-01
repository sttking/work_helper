package com.daquv.quvi;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 범위 축을 지목하는 HTTP 핸들러 중 스코프 게이트를 안 거치는 것 = 0.
 *
 * <p>잠그는 주장: 요청이 실어 온 좌표(universeId·versionId·connectionId, 그리고 운영자 scope 경로
 * 아래의 id)로 남의 Universe 를 읽거나 고칠 수 없다. 판정은 호출자 신원에서만 유도하며 표면마다
 * 복붙하지 않는다.
 *
 * <p>이 테스트가 있는 이유는 <b>누락이 안 보이기 때문</b>이다 — 게이트가 빠진 표면은 200 을 내고,
 * 화면은 그 표면에 남의 id 를 넣지 않으므로 사람 눈에도 안 띈다. 새 표면이 붙을 때마다 사람이
 * 기억해야 하는 규칙은 언젠가 한 번 잊힌다.
 *
 * <p>탐지 방식은 두 갈래다:
 * <ol>
 *   <li><b>파라미터 이름</b> — {@code universeId}·{@code versionId}·{@code connectionId} 등 축을 직접
 *       지목하는 이름을 받는 핸들러.
 *   <li><b>운영자 scope 경로 아래의 id</b> — {@code /semantic-layer}·{@code /api/eval}·
 *       {@code /introspection} 아래에서 id 하나로 대상을 지목하는 핸들러. 이름이 {@code id} 여도 잡힌다.
 * </ol>
 * 게이트 호출은 <b>같은 클래스 안에서 전이적으로</b> 인정한다 — 컨트롤러들이 {@code requireOwnVersion}
 * 같은 private 헬퍼로 한 번 감싸 쓰기 때문이다.
 *
 * <p>본문(@RequestBody)이 실어 오는 축은 여기서 안 잡힌다 — 시그니처에 안 보이기 때문이다. 즉 이
 * 테스트는 <b>바닥</b>이지 천장이 아니다.
 *
 * Rule: AR-C7, AR-I1, AR-I17, SL-C10
 */
class UniverseScopeGuardCoverageTest {

    private static final String CONTROLLER_PACKAGE = "com.daquv.quvi.controller";
    private static final String GUARD = "com.daquv.quvi.service.universe.UniverseScopeGuard";

    /** 축을 직접 지목하는 파라미터 이름. */
    private static final Set<String> SCOPED_PARAM_NAMES = Set.of(
            "universeId", "versionId", "connectionId", "dbConnectionId",
            "tableId", "columnId", "expressionId", "joinId", "contextId",
            "evalCaseId", "runId", "evalRunId", "resultId");

    /**
     * 범위가 감싼 재료를 다루는 경로 — 이 아래에서 id 로 대상을 지목하면 그 id 는 고객 데이터의
     * 좌표다. 등급 바닥은 서로 다르다({@code /scope} 는 customer, 나머지는 admin) — 여기서 보는 것은
     * 등급이 아니라 <b>축</b>이고, 바닥이 낮은 쪽일수록 이 규칙이 더 필요하다.
     */
    private static final List<String> OPERATOR_SCOPE_PREFIXES = List.of(
            "/semantic-layer", "/api/eval", "/introspection", "/scope");

    /**
     * 발화 목록의 {@code universeId} 는 <b>좁히기만</b> 하는 좌표다 — 요청이 이 값으로 얻는 것이
     * 없다. 자기 범위에 매인 운영자에게는 통째로 무시되고(TraceReadService 가 신원에서 푼 범위를
     * 우선한다), 범위를 안 가리는 행위자에게만 <b>이미 전부 보이는 집합</b>을 줄이는 데 쓰인다.
     *
     * <p>게이트를 걸 수 없는 이유가 그 자체로 근거다: {@code require*} 는 "내 범위와 같은가" 를
     * 재고 master 우회가 없으므로, 범위를 안 가리는 행위자가 자기 화면의 범위별 내역을 눌러 들어가는
     * 순간 거절된다 — 게이트는 여기서 지킬 것이 없고 막을 것만 있다.
     */
    private static final String TRACE_NARROWING_REASON =
            "범위를 좁히기만 하는 좌표 — 신원에서 푼 범위가 있으면 무시되고, 없을 때만 "
                    + "이미 보이는 집합을 줄인다. 넓히는 경로가 없어 게이트가 잴 대상이 아니다.";

    /**
     * 예외는 사유와 함께만 산다. 키는 {@code SimpleName#method}, 또는 클래스 전체면 {@code SimpleName#*}.
     */
    private static final Map<String, String> ALLOWED = Map.of(
            "UniverseController#*",
            "범위 축 표면 자체다 — 내용물 게이트가 아니라 master 판정(UniverseCrudService·"
                    + "UniverseDeletionService)과 가시성 필터가 이 컨트롤러 안에서 판정을 소유한다.",
            "SemanticLayerController#manifestForSql",
            "스코프를 요청이 아니라 인증 신원에서 유도한다 — version·소스·dialect 를 전부 서버가 푼다.",
            "SemanticLayerController#getImportTemplate",
            "대상이 없다 — 저장된 것을 읽지 않고 빈 양식을 만들어 준다.",
            "TraceController#listWorkflows", TRACE_NARROWING_REASON,
            // 분석 근거 모아 보기 — 범위 판정을 TraceReadService.readScope 로 발화 목록과 공유한다.
            "AnalysisEvidenceController#summary", TRACE_NARROWING_REASON,
            "AnalysisEvidenceController#records", TRACE_NARROWING_REASON,
            "AnalysisEvidenceController#overview", TRACE_NARROWING_REASON);

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(CONTROLLER_PACKAGE);
    }

    /**
     * 반드시 "게이트 필요" 로 분류됐어야 하는 핸들러 — 리플렉션이 조용히 깨져 아무것도 안 잡히는
     * vacuously green 을 막는 바닥이다. 파라미터 이름을 못 읽으면({@code -parameters} 미적용) 위 규칙
     * 둘이 동시에 무력화되는데, 그 상태의 증상은 <b>전부 통과</b>라 위반과 구별되지 않는다.
     */
    private static final Set<String> EXPECTED_FLOOR = Set.of(
            "SemanticLayerController#getSemanticTables",
            "SemanticLayerController#deleteExpression",
            "InformationSchemaController#getTables",
            "EvalExecutionController#getEvalCases",
            "SlVersionController#deleteVersion",
            // 읽기 표면도 같은 바닥에 걸린다 — 여기가 비면 /scope 규칙만 조용히 무력화된다.
            "ScopeVersionController#diffBranchVsMain",
            "ScopeEvalController#getResultDetail");

    @Test
    void detectionRulesActuallyFire() {
        List<String> detected = new ArrayList<>();
        for (JavaClass controller : classes) {
            if (!controller.isAnnotatedWith(RestController.class)) {
                continue;
            }
            String basePath = basePathOf(controller);
            for (JavaMethod method : controller.getMethods()) {
                Method reflected = reflect(method);
                if (reflected == null || mappingOf(reflected) == null) {
                    continue;
                }
                if (needsGate(reflected, basePath)) {
                    detected.add(controller.getSimpleName() + "#" + reflected.getName());
                }
            }
        }
        assertThat(detected)
                .as("탐지 규칙이 실제로 도는지 — 여기가 비면 아래 커버리지 테스트는 항상 통과한다. "
                        + "파라미터 이름을 못 읽는 상태(-parameters 미적용)가 대표적 원인이다.")
                .containsAll(EXPECTED_FLOOR);
    }

    @Test
    void everyScopedHandlerGoesThroughTheGuard() {
        List<String> violations = new ArrayList<>();

        for (JavaClass controller : classes) {
            if (!controller.isAnnotatedWith(RestController.class)) {
                continue;
            }
            if (ALLOWED.containsKey(controller.getSimpleName() + "#*")) {
                continue;
            }
            Set<String> gated = gatedMethodsOf(controller);
            String basePath = basePathOf(controller);

            for (JavaMethod method : controller.getMethods()) {
                Method reflected = reflect(method);
                if (reflected == null || mappingOf(reflected) == null) {
                    continue;
                }
                if (ALLOWED.containsKey(controller.getSimpleName() + "#" + reflected.getName())) {
                    continue;
                }
                if (!needsGate(reflected, basePath)) {
                    continue;
                }
                if (!gated.contains(method.getFullName())) {
                    violations.add(controller.getSimpleName() + "#" + reflected.getName());
                }
            }
        }

        assertThat(violations)
                .as("범위 축을 지목하는 핸들러는 UniverseScopeGuard 를 거쳐야 한다. "
                        + "게이트가 빠지면 남의 Universe 의 정의·테스트·메타데이터가 그대로 나간다. "
                        + "게이트를 걸거나, 정말 대상이 아니면 ALLOWED 에 사유와 함께 등록할 것:\n"
                        + String.join("\n", violations))
                .isEmpty();
    }

    // ── 게이트 호출 여부 (같은 클래스 안에서 전이적) ──────────────────────────

    private static Set<String> gatedMethodsOf(JavaClass controller) {
        Map<String, Set<String>> ownCalls = new HashMap<>();
        Set<String> gated = new HashSet<>();

        for (JavaMethod method : controller.getMethods()) {
            Set<String> callsWithinClass = new HashSet<>();
            for (JavaMethodCall call : method.getMethodCallsFromSelf()) {
                String owner = call.getTarget().getOwner().getFullName();
                if (GUARD.equals(owner)) {
                    gated.add(method.getFullName());
                } else if (owner.equals(controller.getFullName())) {
                    callsWithinClass.add(call.getTarget().getFullName());
                }
            }
            ownCalls.put(method.getFullName(), callsWithinClass);
        }

        // 헬퍼를 거쳐 부르는 경우까지 — 더 늘지 않을 때까지 전파한다.
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<String, Set<String>> entry : ownCalls.entrySet()) {
                if (gated.contains(entry.getKey())) {
                    continue;
                }
                for (String callee : entry.getValue()) {
                    if (gated.contains(callee)) {
                        gated.add(entry.getKey());
                        grew = true;
                        break;
                    }
                }
            }
        }
        return gated;
    }

    // ── 대상 판정 ─────────────────────────────────────────────────────────────

    /**
     * <b>이름과 타입을 함께</b> 본다. 이름만 보면 같은 단어가 다른 domain 의 핸들을 가리키는 자리에서
     * 오탐이 난다 — Query Guard Agent의 {@code runId} 는 {@code String} 이고 {@code quvi_eval_run.id} 와
     * 아무 관계가 없다. 이 축의 좌표는 예외 없이 {@code Long}/{@code Integer} 라, 숫자가 아니면
     * 이 축의 값이 아니다.
     */
    private static boolean needsGate(Method handler, String basePath) {
        boolean underOperatorScope = isUnderOperatorScope(basePath + pathOf(handler));
        for (Parameter parameter : handler.getParameters()) {
            String name = boundName(parameter);
            if (name == null || !isNumeric(parameter)) {
                continue;
            }
            if (SCOPED_PARAM_NAMES.contains(name)) {
                return true;
            }
            if (underOperatorScope && looksLikeId(name)) {
                return true;
            }
        }
        return false;
    }

    /** @return @RequestParam/@PathVariable 로 바인딩되는 이름. 아니면 null */
    private static String boundName(Parameter parameter) {
        RequestParam requestParam = parameter.getAnnotation(RequestParam.class);
        if (requestParam != null) {
            return firstNonBlank(requestParam.name(), requestParam.value(), parameter.getName());
        }
        PathVariable pathVariable = parameter.getAnnotation(PathVariable.class);
        if (pathVariable != null) {
            return firstNonBlank(pathVariable.name(), pathVariable.value(), parameter.getName());
        }
        return null;
    }

    private static boolean isNumeric(Parameter parameter) {
        Class<?> type = parameter.getType();
        return type == Long.class || type == Integer.class
                || type == long.class || type == int.class;
    }

    private static boolean looksLikeId(String name) {
        return name.equals("id") || name.endsWith("Id");
    }

    private static boolean isUnderOperatorScope(String path) {
        for (String prefix : OPERATOR_SCOPE_PREFIXES) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static String basePathOf(JavaClass controller) {
        Class<?> reflected;
        try {
            reflected = controller.reflect();
        } catch (RuntimeException e) {
            return "";
        }
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(reflected, RequestMapping.class);
        return mapping == null || mapping.value().length == 0 ? "" : mapping.value()[0];
    }

    private static String pathOf(Method handler) {
        RequestMapping mapping = mappingOf(handler);
        return mapping == null || mapping.value().length == 0 ? "" : mapping.value()[0];
    }

    private static RequestMapping mappingOf(Method handler) {
        return AnnotatedElementUtils.findMergedAnnotation(handler, RequestMapping.class);
    }

    private static Method reflect(JavaMethod method) {
        try {
            return method.reflect();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate;
            }
        }
        return null;
    }
}
