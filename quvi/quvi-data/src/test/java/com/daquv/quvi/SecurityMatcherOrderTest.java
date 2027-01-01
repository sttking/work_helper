package com.daquv.quvi;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — SecurityConfig 가 선언한 역할 매처들이 서로를 삼키지 않고 제자리에 있다.
 *
 * <p>잠그는 주장 다섯: (1) Universe 를 만들고 없애는 것은 System Admin 만 할 수 있고 — 범위 <i>안의</i>
 * 내용물은 반대로 역할이 아니라 범위로 갈린다, (2) <b>배정은 그 System Admin 줄에 있지 않다</b> —
 * 어느 범위로 세울 수 있는지는 매처가 아니라 범위 게이트가 잰다, (3) 자기 범위를 <i>읽는</i>
 * 표면은 로그인한 누구나 선다, (4) Document 의 역할 문턱은 핸들러 본문이 아니라 매처가 건다,
 * (5) Starter Question 저작은 운영자 줄에 먹히지 않고 Semantic Layer 역할에게도 열린다.
 *
 * <p>순서가 invariant 인 이유: Spring Security 의 매처는 <b>첫 매칭이 이긴다</b>. 두 줄의 순서가
 * 뒤집히면 넓은 {@code /universes/**}(Universe Admin·System Admin)가 좁은 System Admin 줄을 먼저 삼켜,
 * 조립·배정·해체가 Universe Admin 에게 열린다. 그 회귀는 <b>응답이 200 이라 화면에서 안 보이고</b>, 권한
 * 누수는 Universe Admin 이 남의 범위를 배정받는 시점에야 드러난다.
 *
 * <p>왜 소스를 읽는가: 이 순서는 빌더 호출의 순서라 런타임 객체로 다시 꺼낼 수 있는 구조가 아니다
 * ({@code SecurityFilterChain} 은 조합된 필터 목록만 노출한다). 대신 이 테스트는 <b>줄의 존재와
 * 순서</b>만 본다 — 매처 표현식을 고치면 여기도 같이 고쳐야 하고, 그것이 의도다.
 *
 * Rule: AR-C6, AR-C8, SQ-I4
 */
class SecurityMatcherOrderTest {

    private static final Path SECURITY_CONFIG = Path.of(
            "src/main/java/com/daquv/quvi/config/security/SecurityConfig.java");

    private static final String SYSTEM_ADMIN_WRITE_MATCHER = "\"/universes/*/delete\"";
    private static final String ASSIGN_MATCHER = "\"/universes/*/assign\"";
    private static final String ADMIN_CURATION_MATCHER = "\"/universes/**\"";
    private static final String SCOPE_READ_MATCHER = "\"/scope/**\"";
    private static final String DOCUMENT_MATCHER = "\"/document/**\"";
    private static final String STARTER_QUESTION_MATCHER = "\"/universes/*/starter-questions/**\"";
    private static final String ADMIN_CURATION_CATCH_ALL = "requestMatchers(\"/universes/**\")";

    @Test
    void universeAxisWritesAreDeclaredBeforeTheAdminCurationScope() throws Exception {
        List<String> lines = Files.readAllLines(SECURITY_CONFIG, StandardCharsets.UTF_8);

        int systemAdminLine = indexOfLineContaining(lines, SYSTEM_ADMIN_WRITE_MATCHER);
        int adminLine = indexOfLineContaining(lines, ADMIN_CURATION_MATCHER);

        assertThat(systemAdminLine)
                .as("Universe 축 쓰기의 System Admin 매처(%s)가 사라졌다 — 조립·해체가 Universe Admin 에게 열린다.",
                        SYSTEM_ADMIN_WRITE_MATCHER)
                .isGreaterThanOrEqualTo(0);
        assertThat(adminLine)
                .as("운영자 큐레이션 매처(%s)가 사라졌다.", ADMIN_CURATION_MATCHER)
                .isGreaterThanOrEqualTo(0);
        assertThat(systemAdminLine)
                .as("매처는 첫 매칭이 이긴다 — System Admin 줄이 /universes/** 보다 뒤에 오면 "
                        + "조립·해체가 Universe Admin 에게 열린다. 두 줄의 순서를 되돌릴 것.")
                .isLessThan(adminLine);
    }

    /**
     * 잠그는 주장: <b>배정은 System Admin 전용 매처에 묶이지 않는다.</b> 전 범위로 세우는 사람(System Admin·
     * Access Admin)과 자기가 선 범위로만 세우는 Universe Admin 의 두 단계는 매처가 표현할 수 있는 것이
     * 아니라 대상 범위를 보는 게이트만 표현할 수 있다. 배정을 System Admin 줄로 되돌리면 Universe Admin 은 자기
     * 범위에도 사람을 못 세우고(403), 그 회귀는 "권한 설정 문제" 로 보고되어 원인이 이 줄이라는 단서가 없다.
     * 배정 줄이 따로 있다면 그것은 문을 넓히려는 것이어야 한다 — Universe Admin 을 품어야 한다.
     */
    @Test
    void assignmentIsNotPinnedToTheSystemAdminOnlyMatcher() throws Exception {
        String source = Files.readString(SECURITY_CONFIG, StandardCharsets.UTF_8);
        int matcherAt = source.indexOf(ASSIGN_MATCHER);
        if (matcherAt < 0) {
            return;
        }
        String afterMatcher = source.substring(matcherAt, Math.min(source.length(), matcherAt + 200));
        assertThat(afterMatcher)
                .as("배정(%s)이 System Admin 전용으로 눌렸다 — Universe Admin 이 자기 범위에 사람을 세우지 못한다. "
                        + "어느 범위로 세울 수 있는지는 UniverseScopeGuard 가 잰다.", ASSIGN_MATCHER)
                .contains("\"UNIVERSE_ADMIN\"")
                .doesNotContain("hasRole(\"SYSTEM_ADMIN\")");
    }

    /** System Admin 줄이 정말 System Admin 을 요구하는지 — 순서만 맞고 문턱이 느슨해지는 회귀를 함께 막는다. */
    @Test
    void theUniverseAxisMatcherRequiresSystemAdmin() throws Exception {
        String source = Files.readString(SECURITY_CONFIG, StandardCharsets.UTF_8);
        int matcherAt = source.indexOf(SYSTEM_ADMIN_WRITE_MATCHER);
        assertThat(matcherAt).isGreaterThanOrEqualTo(0);

        String afterMatcher = source.substring(matcherAt,
                Math.min(source.length(), matcherAt + 200));
        assertThat(afterMatcher)
                .as("Universe 축 쓰기는 System Admin 전용이다 — hasAnyRole(\"UNIVERSE_ADMIN\", ...) 로 넓히지 말 것.")
                .contains("hasRole(\"SYSTEM_ADMIN\")");
    }

    /**
     * 잠그는 주장: <b>자기 범위를 읽는 표면은 로그인한 누구나({@code SIGNED_IN}) 선다.</b>
     *
     * <p>위 두 테스트와 회귀 방향이 반대라 별도 단언이 필요하다. 저쪽은 문턱이 <i>내려가는</i>
     * 회귀(System Admin 줄이 운영자 줄에 먹힘)를 막고, 여기는 문턱이 <i>올라가는</i> 회귀를 막는다 —
     * 누군가 "읽기도 운영 표면이니 운영자로" 라고 좁히면 이 ADR 이 만든 것이 통째로 사라지는데,
     * 그 회귀의 증상은 403 이라 "권한 설정 문제" 로 보고되고 원인이 이 줄이라는 단서가 없다.
     */
    @Test
    void theSelfScopeReadSurfaceKeepsItsSignedInFloor() throws Exception {
        String source = Files.readString(SECURITY_CONFIG, StandardCharsets.UTF_8);
        int matcherAt = source.indexOf(SCOPE_READ_MATCHER);
        assertThat(matcherAt)
                .as("자기 범위 읽기 표면의 매처(%s)가 사라졌다 — floor 가 anyRequest().authenticated() 로 "
                        + "떨어져 이 prefix 의 문턱이 무엇인지 물을 곳이 없어진다.", SCOPE_READ_MATCHER)
                .isGreaterThanOrEqualTo(0);

        String afterMatcher = source.substring(matcherAt,
                Math.min(source.length(), matcherAt + 200));
        assertThat(afterMatcher)
                .as("읽기 표면은 로그인한 누구나 선다 — hasAnyRole(\"UNIVERSE_ADMIN\", \"SYSTEM_ADMIN\") 로 좁히지 말 것. "
                        + "무엇이 보이는지는 역할이 아니라 UniverseScopeGuard(범위)가 정한다.")
                .contains("\"SIGNED_IN\"");
    }

    /**
     * 잠그는 주장: <b>Document 의 역할 문턱은 핸들러 본문이 아니라 매처가 건다.</b> 핸들러마다 거는 방식은
     * 새 핸들러가 그 한 줄을 잊으면 조용히 floor 없이 열린다.
     */
    @Test
    void documentHasAMatcherFloor() throws Exception {
        String source = Files.readString(SECURITY_CONFIG, StandardCharsets.UTF_8);
        int matcherAt = source.indexOf(DOCUMENT_MATCHER);
        assertThat(matcherAt)
                .as("Document 관리 표면의 매처(%s)가 사라졌다 — floor 가 다시 핸들러 30개의 규율에만 걸린다.",
                        DOCUMENT_MATCHER)
                .isGreaterThanOrEqualTo(0);
        assertThat(source.substring(matcherAt, Math.min(source.length(), matcherAt + 200)))
                .as("Document 는 curation reader 가 읽는다 — Version 의 행이라 Semantic Layer 와 같은 사람이다.")
                .contains("hasAnyRole(\"UNIVERSE_ADMIN\", \"SYSTEM_ADMIN\", \"SL_EDITOR\", \"AUDITOR\")");
    }

    /**
     * 잠그는 주장: <b>Starter Question 저작은 Semantic Layer Editor 역할 하나로 선다.</b> 그 경로가 {@code /universes/**} 의
     * 운영자 줄(Universe Admin·System Admin)에 먼저 걸리면 판정이 "운영자이면서 Semantic Layer Editor" 가 되어, Semantic
     * Layer Editor 혼자서는 검토 화면은 열리고 모든 저장·판정이 막힌다.
     */
    @Test
    void starterQuestionAuthoringAdmitsTheSemanticLayerRolesBeforeTheOperatorCatchAll() throws Exception {
        List<String> lines = Files.readAllLines(SECURITY_CONFIG, StandardCharsets.UTF_8);
        int starterLine = indexOfLineContaining(lines, STARTER_QUESTION_MATCHER);
        int catchAllLine = indexOfLineContaining(lines, ADMIN_CURATION_CATCH_ALL);

        assertThat(starterLine)
                .as("Starter Question 저작 매처(%s)가 사라졌다 — 저작이 운영자 줄로 떨어진다.", STARTER_QUESTION_MATCHER)
                .isGreaterThanOrEqualTo(0);
        assertThat(starterLine)
                .as("매처는 첫 매칭이 이긴다 — Starter Question 줄이 /universes/** 운영자 줄보다 뒤면 Semantic Layer Editor 가 막힌다.")
                .isLessThan(catchAllLine);
        String afterMatcher = String.join("\n", lines.subList(starterLine, Math.min(lines.size(), starterLine + 3)));
        assertThat(afterMatcher)
                .as("Starter Question 저작은 Semantic Layer 역할에게 열린다 — 판정은 컨트롤러의 역할·범위 게이트다.")
                .contains("\"SL_EDITOR\"");
    }

    private static int indexOfLineContaining(List<String> lines, String needle) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(needle)) {
                return i;
            }
        }
        return -1;
    }
}
