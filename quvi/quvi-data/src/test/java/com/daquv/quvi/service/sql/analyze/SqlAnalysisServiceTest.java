package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 분석 파사드의 조립과 <b>소비자가 읽는 표면</b>.
 *
 * <p>이 자리는 engine {@code /sql/analyze}·{@code /sql/compile} 을 HTTP 로 부르던 곳이다. 왕복도,
 * 그 왕복이 남긴 JSON 캐리어도 사라졌지만 <b>소비자가 스무 곳이 넘는다는 사실은 그대로다</b> —
 * 이제 계약을 지는 것이 키 이름이 아니라 이 접근자들이다. 하나가 빈 값·null 로 퇴화해도 소비자는
 * 예외가 아니라 <b>조용한 빈 결과</b>를 받는다.
 *
 * <p>함께 잠그는 둘:
 * <ul>
 *   <li>manifest 를 <b>언제 읽는가</b> — compile 은 문법 판정이라 SL 을 읽을 이유가 없다. 읽으면
 *       카탈로그 검증·편집기 경로가 매 호출마다 DB 조립을 물고 간다.</li>
 *   <li>manifest 가 <b>없을 때</b>도 분석이 선다 — gold 경로와 카탈로그 검증이 그 형태로 부른다.</li>
 * </ul>
 */
@DisplayName("SQL 분석 파사드")
class SqlAnalysisServiceTest {

    private static final Map<String, Object> MANIFEST = Map.of(
            "semantic_tables", List.of(Map.of(
                    "name", "거래뷰",
                    "node_relation", Map.of("alias", "TRX_BASE", "schema_name", "SALES"),
                    "columns", List.of(
                            Map.of("name", "은행명", "column", "BANK_NM"),
                            Map.of("name", "금액", "column", "AMT")))),
            "expressions", List.of());

    private static SemanticLayerLoader loaderOf(Map<String, Object> manifest) {
        SemanticLayerLoader loader = mock(SemanticLayerLoader.class);
        when(loader.loadSemanticLayer()).thenReturn(manifest);
        return loader;
    }

    private static SqlAnalysisService service(SemanticLayerLoader loader) {
        return new SqlAnalysisService(loader, "postgres");
    }

    @Nested
    @DisplayName("조립")
    class Wiring {

        @Test
        @DisplayName("방언 없이는 만들어지지 않는다 — 나중에 근사로 떨어질 자리를 두지 않는다")
        void dialectIsRequired() {
            assertThatThrownBy(() -> new SqlAnalysisService(null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new SqlAnalysisService(null, "  "))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("manifest 가 없어도 분석은 선다 — 원문만 읽는다")
        void analyzesWithoutAManifest() {
            SqlAnalysisService.AnalyzeSqlResult result =
                    service(null).analyze("SELECT BANK_NM FROM SALES.TRX_BASE", true);

            assertThat(result.isValid()).isTrue();
            assertThat(result.getAppliedRewrites()).isEmpty();
            assertThat(result.getReferences()).isNotNull();
        }

        /** ⚠️ 문법 판정에 SL 을 물리면 편집기 한 번 두드릴 때마다 manifest 조립이 딸려 온다. */
        @Test
        @DisplayName("compile 은 manifest 를 읽지 않는다 — 문법 판정에 SL 은 필요 없다")
        void compileDoesNotTouchTheSemanticLayer() {
            SemanticLayerLoader loader = loaderOf(MANIFEST);

            service(loader).compile("SELECT 1 FROM t");

            verify(loader, never()).loadSemanticLayer();
        }
    }

    @Nested
    @DisplayName("analyze 표면 — 소비자가 이 접근자들로 읽는다")
    class AnalyzeSurface {

        private final SqlAnalysisService.AnalyzeSqlResult result =
                service(loaderOf(MANIFEST))
                        .analyze("SELECT 은행명 FROM 거래뷰 WHERE 은행명 = '국민'", true);

        /**
         * ⚠️ 여기서 잠그는 것은 "값이 맞다" 가 아니라 <b>자리가 비지 않았다</b> 이다. 어느 하나가
         * 빈 목록·null 로 퇴화하면 그 소비자만 조용히 아무 일도 안 하게 된다.
         */
        @Test
        @DisplayName("소비자가 읽는 자리가 하나도 비어 있지 않다")
        void everyConsumedAccessorCarriesSomething() {
            assertThat(result.isValid()).isTrue();
            assertThat(result.getErrors()).isEmpty();
            assertThat(result.getRewrittenSql()).isNotBlank();
            assertThat(result.getReferences()).isNotNull();
            assertThat(result.getReferences().tables()).isNotEmpty();
            assertThat(result.getFeatures()).containsKeys(
                    "has_cte", "has_union", "has_subquery", "has_window_function");
            assertThat(result.getAppliedRewrites()).isNotEmpty();
            assertThat(result.getComparisonSites()).isNotEmpty();
            assertThat(result.getSelectAliasTrace()).isNotNull();
            assertThat(result.getClauseBreakdown())
                    .as("채팅 표가 이걸로 다섯 버킷을 그린다 — null 이면 그 칸이 통째로 빈다")
                    .isNotNull();
        }

        @Test
        @DisplayName("치환 목록이 원문 이름과 물리 이름을 함께 든다")
        void appliedRewritesCarryBothNames() {
            assertThat(result.getAppliedRewrites())
                    .extracting(SqlAnalysisService.AppliedRewrite::from)
                    .contains("거래뷰");
            assertThat(result.getRewrittenSql()).contains("TRX_BASE");
        }

        @Test
        @DisplayName("비교 자리는 번호·컬럼·값을 갖춘 채로 나온다")
        void comparisonSitesAreAssembled() {
            assertThat(result.getComparisonSites())
                    .isNotEmpty()
                    .allSatisfy(site -> {
                        assertThat(site.siteId()).isGreaterThanOrEqualTo(0);
                        assertThat(site.columnName()).isNotBlank();
                        assertThat(site.literals()).isNotEmpty();
                    });
        }

        /** 읽지 못한 것과 "참조가 없다" 는 다르다 — 섞으면 카탈로그 검증이 빈 목록을 통과시킨다. */
        @Test
        @DisplayName("읽지 못하면 사유가 서고 참조는 null 이다")
        void unparseableCarriesErrorsAndNullReferences() {
            SqlAnalysisService.AnalyzeSqlResult broken = service(null).analyze("SELECT * FROM", true);

            assertThat(broken.isValid()).isFalse();
            assertThat(broken.getErrors()).isNotEmpty();
            assertThat(broken.getReferences()).isNull();
        }
    }

    @Nested
    @DisplayName("compile 표면")
    class CompileSurface {

        @Test
        @DisplayName("단일 조회는 read_only 이고 헤더를 함께 낸다")
        void singleSelectIsReadOnlyWithHeaders() {
            SqlAnalysisService.CompileSqlResult compiled =
                    service(null).compile("SELECT id, name AS nm FROM users");

            assertThat(compiled.isValid()).isTrue();
            assertThat(compiled.getStatementCount()).isEqualTo(1);
            assertThat(compiled.isReadOnly()).isTrue();
            assertThat(compiled.getStatementType()).isNotBlank();
            assertThat(compiled.getOutputColumns()).containsExactly("id", "nm");
        }

        /**
         * ⚠️ 여러 문장일 때 {@code readOnly} 는 <b>false 가 아니라 null</b> 이다 — 판정하지 않은
         * 것과 "쓰기다" 를 섞으면 호출자가 {@code Boolean.FALSE.equals} 로 갈랐을 때 통과한다.
         */
        @Test
        @DisplayName("여러 문장이면 판정하지 않은 자리는 null 이다 — 없음과 거짓을 가른다")
        void multiStatementLeavesJudgementsNull() {
            SqlAnalysisService.CompileSqlResult compiled =
                    service(null).compile("SELECT 1 FROM a; DROP TABLE t");

            assertThat(compiled.getStatementCount()).isEqualTo(2);
            assertThat(compiled.isReadOnly()).isNull();
            assertThat(compiled.getStatementType()).isNull();
        }

        @Test
        @DisplayName("읽지 못하면 사유가 함께 나온다 — 편집기가 그것을 그대로 보여 준다")
        void unparseableCarriesTheReason() {
            SqlAnalysisService.CompileSqlResult compiled = service(null).compile("SELEC x FRM");

            assertThat(compiled.isValid()).isFalse();
            assertThat(compiled.getErrorMessage()).isNotBlank();
        }
    }
}
