package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import com.daquv.quvi.service.sql.ExecutionUniverseResolver;
import com.daquv.quvi.service.sql.SqlServiceFactory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — mandatory 규칙이 적용 불가하면(parsing/검증 실패 등) query 를 거부한다(fail-closed).
 * 절대 권한 없는 결과를 실행하지 않는다.
 *
 * <p>셰이퍼 코어가 값으로 돌려준 실패({@code failed})와 던진 예외 모두 서비스 seam 에서 같은 판정을
 * 받아야 한다 — 규칙이 있는 manifest 면 거부, 규칙이 없으면 원본 degrade. 규칙 유무를 판정하다 죽으면
 * 있는 쪽이다. 시간 상한에 걸려 셰이핑을 끝내지 못한 문장도 같은 판정이다.
 *
 * Rule: AS-I7, SX-C2
 */
@DisplayName("권한 셰이핑 실패의 fail-closed")
class AccessShapingServiceFailClosedTest {

    private static final String SQL = "SELECT * FROM emp_info";

    private final AccessShapingService service = AccessShapingFixtures.sameSource(
            mock(SqlServiceFactory.class), mock(SlVersionService.class),
            mock(SemanticService.class), mock(ExecutionUniverseResolver.class));

    private final DbSource conn = DbSource.builder().id(1L).build();

    private AccessShaping shape(AccessShaper shaper) {
        return service.shape(SQL, shaper, conn, SqlExecutionOption.EXECUTE, "t");
    }

    @Test
    @DisplayName("규칙이 있는데 코어가 failed 를 돌려주면 거부한다")
    void failedResultWithRulesIsRejected() {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.hasAccessRules()).thenReturn(true);
        when(shaper.applyAccessRules(any(), any(), any())).thenReturn(ShapeResult.failed("dialect"));

        AccessShaping shaping = shape(shaper);

        assertThat(shaping.rejected()).isTrue();
        assertThat(shaping.sql()).isNull();
        assertThat(shaping.reason()).isNotBlank();
    }

    @Test
    @DisplayName("규칙이 있는데 코어가 예외를 던지면 거부한다")
    void exceptionWithRulesIsRejected() {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.hasAccessRules()).thenReturn(true);
        when(shaper.applyAccessRules(any(), any(), any())).thenThrow(new IllegalStateException("boom"));

        AccessShaping shaping = shape(shaper);

        assertThat(shaping.rejected()).isTrue();
        assertThat(shaping.sql()).isNull();
        // 셰이퍼 내부 오류 문구는 사유에 싣지 않는다.
        assertThat(shaping.reason()).doesNotContain("boom");
    }

    @Test
    @DisplayName("규칙 유무를 판정하다 죽으면 규칙이 있는 쪽으로 보고 거부한다")
    void unknownRulesOnFailureIsRejected() {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.hasAccessRules()).thenThrow(new IllegalStateException("loader"));

        assertThat(shape(shaper).rejected()).isTrue();
    }

    @Test
    @DisplayName("규칙이 없는 배포의 실패는 원본으로 degrade 한다")
    void failureWithoutRulesDegradesToOriginal() {
        AccessShaper failed = mock(AccessShaper.class);
        when(failed.hasAccessRules()).thenReturn(false);
        when(failed.applyAccessRules(any(), any(), any())).thenReturn(ShapeResult.failed("dialect"));

        AccessShaper thrown = mock(AccessShaper.class);
        when(thrown.hasAccessRules()).thenReturn(false);
        when(thrown.applyAccessRules(any(), any(), any())).thenThrow(new IllegalStateException("boom"));

        for (AccessShaper shaper : new AccessShaper[] {failed, thrown}) {
            AccessShaping shaping = shape(shaper);
            assertThat(shaping.rejected()).isFalse();
            assertThat(shaping.applied()).isFalse();
            assertThat(shaping.sql()).isEqualTo(SQL);
        }
    }

    @Test
    @DisplayName("규칙이 있는데 시간 상한에 걸려 셰이핑을 끝내지 못하면 거부한다")
    void abandonedWithRulesIsRejected() {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.hasAccessRules()).thenReturn(true);

        AccessShaping shaping = service.abandoned(SQL, shaper, conn, SqlExecutionOption.EXECUTE);

        assertThat(shaping.rejected()).isTrue();
        assertThat(shaping.sql()).isNull();
    }

    @Test
    @DisplayName("규칙이 없는 배포는 시간 상한에 걸려도 원본으로 간다")
    void abandonedWithoutRulesKeepsOriginal() {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.hasAccessRules()).thenReturn(false);

        AccessShaping shaping = service.abandoned(SQL, shaper, conn, SqlExecutionOption.EXECUTE);

        assertThat(shaping.rejected()).isFalse();
        assertThat(shaping.sql()).isEqualTo(SQL);
    }
}
