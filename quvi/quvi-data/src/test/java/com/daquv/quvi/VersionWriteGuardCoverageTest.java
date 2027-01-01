package com.daquv.quvi;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — version 의 내용(Semantic Layer·Code Mapping·Eval Case·배선·context)을 저장소에 쓰는 클래스 중 version 쓰기
 * 게이트에 기대지 않는 것 = 허용 목록뿐.
 *
 * <p>잠그는 주장: 사람·agent 가 version 을 고치는 길은 전부 쓰기 게이트를 지나고, 그래서 active main 을 겨눈 쓰기는 한 가지
 * 거절(main 의 좌표를 싣는다)로 끝난다 — 화면의 공용 쓰기 계층은 그 거절 하나로 Branch 를 묻는다. 게이트를 거치지 않는 새 쓰기
 * 길은 main 을 조용히 고치거나, 다른 문장으로 거절해 화면이 Branch 를 묻지 못하게 한다.
 *
 * <p>판정은 클래스 단위다 — 그 클래스가 게이트(또는 게이트를 감싼 {@code EvalCaseVersionService})에 의존하는가. 메서드마다
 * 게이트를 탔는지는 보지 않으므로 이 테스트는 <b>바닥</b>이다: 게이트 없는 새 서비스를 잡지, 게이트를 가진 서비스의 새 메서드가
 * 게이트를 빠뜨리는 것은 잡지 못한다. text_store 에 사는 version 값(설정·Tool Tuning)도 저장소 호출이 아니라 여기 안 잡힌다.
 *
 * Rule: SV-C16
 */
class VersionWriteGuardCoverageTest {

    private static final String REPO = "com.daquv.quvi.repository.";

    /** version 마다 사본을 갖는 내용의 저장소. version 의 생애(LayerVersion)·PR 기록·실행 기록은 내용이 아니라 빠진다. */
    private static final Set<String> VERSION_CONTENT = Set.of(
            REPO + "SemanticTableRepository", REPO + "SemanticColumnRepository", REPO + "SemanticExpressionRepository",
            REPO + "SemanticJoinRepository", REPO + "SemanticAccessRuleRepository",
            REPO + "CodeMappingRepository", REPO + "CodeValueRepository",
            REPO + "DocumentQueryRepository", REPO + "DocumentEntryRepository",
            REPO + "DecodingRuleRepository", REPO + "DecodingRuleParamRepository",
            REPO + "EvalCaseRepository", REPO + "EvalCaseToolLimitRepository",
            REPO + "NodeConfigRepository", REPO + "AgentCustomContextRepository",
            REPO + "PromptMainRepository", REPO + "ToolMainRepository", REPO + "ResponseFormatMainRepository");

    private static final Pattern MUTATION = Pattern.compile("^(save|delete|insert|update|remove).*");

    private static final Set<String> GUARDS = Set.of(
            "com.daquv.quvi.service.sl.VersionWriteGuard",
            "com.daquv.quvi.service.eval.EvalCaseVersionService");

    /** 게이트 밖에서 version 내용을 쓰는 것이 맞는 자리 — 사람의 편집이 아니라 version 자체를 만들고 옮기고 지우는 일이다. */
    private static final Map<String, String> ALLOWED = Map.ofEntries(
            Map.entry("com.daquv.quvi.config.bootstrap.SeedLoader", "기동이 제품 소유 행을 각 Universe 에 맞춘다"),
            Map.entry("com.daquv.quvi.migration.boot.CodeMappingVersionAxisMigration", "기동 이행 — version 이 없던 옛 행을 version 에 싣는다"),
            Map.entry("com.daquv.quvi.migration.boot.EvalCaseOwnedColumnsMigration", "기동 이행 — Eval Case 의 text_store 칸을 그 행의 컬럼으로 옮긴다"),
            Map.entry("com.daquv.quvi.migration.boot.ExpressionReferenceableColumnMigration", "기동 이행 — expression 의 부를 수 있음 표시를 text_store 칸에서 그 행의 컬럼으로 옮긴다"),
            Map.entry("com.daquv.quvi.migration.boot.UnverifiedColumnMigration", "기동 이행 — semantic table 의 Unverified 표시를 text_store 칸에서 그 행의 컬럼으로 옮긴다"),
            Map.entry("com.daquv.quvi.service.universe.teardown.SemanticLayerTeardown",
                    "Universe 해체 — version 밖에 남은 Code Mapping 을 지운다"),
            Map.entry("com.daquv.quvi.service.universe.teardown.DocumentTeardown",
                    "Universe 해체 — 그 Universe 의 Document Query·쓴 Document 항목을 지운다"),
            Map.entry("com.daquv.quvi.service.universe.teardown.DecodingRuleTeardown",
                    "Universe 해체 — version 사슬이 닿지 않은 그 Universe 의 Decoding Rule 을 지운다"),
            Map.entry("com.daquv.quvi.service.decoding.DecodingRuleVersionService",
                    "Decoding Rule 의 fork 복사·version 삭제·diff 반영"),
            Map.entry("com.daquv.quvi.service.universe.teardown.UniverseConfigTeardown",
                    "Universe 해체 — 그 Universe 의 배선을 지운다"),
            Map.entry("com.daquv.quvi.service.agent.DefaultNodeConfigSeeder", "배선이 하나도 없는 범위에 기본 배선을 심는다"),
            Map.entry("com.daquv.quvi.service.agent.NodeConfigResolver",
                    "읽는 길의 자동 복구 — 카탈로그와 어긋난 배선을 맞추고, 고정된 사본(PR·병합·닫힘)에는 쓰지 않는다"),
            Map.entry("com.daquv.quvi.service.agent.WiringVersioning", "배선의 fork 복사·merge 적용·version 삭제·이행"),
            Map.entry("com.daquv.quvi.service.sl.SlCascadeService",
                    "게이트를 지난 편집(SemanticLayerService·SemanticContextRenameCascade)이 부르는 cascade"),
            Map.entry("com.daquv.quvi.service.sl.codemapping.CodeMappingVersionService",
                    "Code Mapping 의 fork 복사·version 삭제·diff 반영"),
            Map.entry("com.daquv.quvi.service.sl.codemapping.ManualValueSync",
                    "수기 값을 값 단위로 맞추는 도우미 — 게이트를 지난 가져오기(CodeMappingPortabilityService)와 diff 반영(CodeMappingVersionService)이 부른다"),
            Map.entry("com.daquv.quvi.service.document.DocumentVersionService",
                    "Document Query·쓴 Document 항목의 fork 복사·version 삭제·diff 반영"),
            Map.entry("com.daquv.quvi.service.document.DocumentQueryStatusService",
                    "active main 의 문장에 마지막 정합 결과를 남긴다 — 관측이지 편집이 아니다"),
            Map.entry("com.daquv.quvi.migration.boot.DocumentQueryVersionAxisMigration",
                    "기동 이행 — version 이 없던 옛 문장을 active main 에 싣는다"),
            Map.entry("com.daquv.quvi.migration.boot.SettingToolsWiringMigration",
                    "기동 이행 — 옛 설정 도구를 이어받은 node 에 갈라진 설정 쌍을 한 번 붙인다"));

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.daquv.quvi");
    }

    @Test
    void everyWriterOfVersionContentLeansOnTheWriteGuard() {
        Set<String> unguarded = new TreeSet<>();
        for (JavaClass owner : classes) {
            if (owner.getPackageName().startsWith("com.daquv.quvi.repository")) continue;
            if (!writesVersionContent(owner) || leansOnGuard(owner)) continue;
            String name = topLevel(owner).getName();
            if (!ALLOWED.containsKey(name)) unguarded.add(name);
        }
        assertThat(unguarded)
                .as("version 내용을 쓰지만 VersionWriteGuard 에 기대지 않는다 — 게이트를 타게 하거나, 사람의 편집이 아닌 일이면 사유와 함께 ALLOWED 에 둔다")
                .isEmpty();
    }

    @Test
    void theAllowListHasNoStaleEntries() {
        Set<String> stale = new TreeSet<>(ALLOWED.keySet());
        for (JavaClass owner : classes) {
            if (writesVersionContent(owner) && !leansOnGuard(owner)) stale.remove(topLevel(owner).getName());
        }
        assertThat(stale).as("더는 version 내용을 쓰지 않거나 게이트에 기대게 된 허용 항목 — 지운다").isEmpty();
    }

    private static boolean writesVersionContent(JavaClass owner) {
        for (JavaMethodCall call : owner.getMethodCallsFromSelf()) {
            if (VERSION_CONTENT.contains(call.getTargetOwner().getName()) && MUTATION.matcher(call.getName()).matches()) {
                return true;
            }
        }
        return false;
    }

    // 내부 클래스·람다는 바깥 클래스의 게이트를 쓴다.
    private static boolean leansOnGuard(JavaClass owner) {
        return topLevel(owner).getDirectDependenciesFromSelf().stream()
                .anyMatch(d -> GUARDS.contains(d.getTargetClass().getName()))
                || owner.getDirectDependenciesFromSelf().stream()
                .anyMatch(d -> GUARDS.contains(d.getTargetClass().getName()));
    }

    private static JavaClass topLevel(JavaClass c) {
        JavaClass top = c;
        while (top.getEnclosingClass().isPresent()) top = top.getEnclosingClass().get();
        return top;
    }
}
