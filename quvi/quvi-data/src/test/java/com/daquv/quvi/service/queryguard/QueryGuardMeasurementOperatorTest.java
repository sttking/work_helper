package com.daquv.quvi.service.queryguard;

import java.util.Optional;

import com.daquv.quvi.repository.QueryGuardConnectionSettingRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.entity.QueryGuardConnectionSetting;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.User;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 실측 담당자는 고르는 값이 아니라 <b>safe pool 을 차단 시작 최소 건수 위로
 * 올린 사람</b>이고, 내려갔다 다시 넘으면 그때 넘긴 사람으로 바뀐다.
 *
 * <p>지키는 주장 셋:
 * <ul>
 *   <li>넘긴 행위만 담당자를 정한다 — 이미 넘어 있던 pool 에 한 건 더 넣은 사람은 담당자가 아니다.</li>
 *   <li>임계를 내려 넘긴 사람도 같은 판정을 거친다 — 안 그러면 게이트를 켠 사람이 담당자가 되지
 *       않는다.</li>
 *   <li>재통과 때 덮어쓴다 — 담당자는 선언한 값이 아니라 지금 이 pool 을 그 상태로 만든 사람이라는
 *       사실의 이름이다.</li>
 * </ul>
 *
 * Rule: YJ-A1, YJ-Q046
 */
class QueryGuardMeasurementOperatorTest {

    private static final long CONN_ID = 7L;
    private static final int MIN_POOL = 20;

    private final QueryGuardConnectionSettingRepository settingRepository =
            mock(QueryGuardConnectionSettingRepository.class);
    private final QueryGuardSqlRepository sqlRepository = mock(QueryGuardSqlRepository.class);
    private final QueryGuardSettingsResolver settingsResolver = mock(QueryGuardSettingsResolver.class);
    // 유효 판정은 실물을 쓴다 — 빈 자리와 없어진 사람이 같은 사유로 접히는지가 이 테스트의 절반이다.
    private final UserRepository userRepository = mock(UserRepository.class);
    private final DesignatedOperator designatedOperator = new DesignatedOperator(userRepository);

    private final QueryGuardMeasurementOperator operator = new QueryGuardMeasurementOperator(
            settingRepository, sqlRepository, settingsResolver, designatedOperator);

    private QueryGuardConnectionSetting stored;

    @BeforeEach
    void setUp() {
        when(settingsResolver.minSafePoolSizeFor(CONN_ID)).thenReturn(MIN_POOL);
        when(settingRepository.findById(CONN_ID))
                .thenAnswer(inv -> Optional.ofNullable(stored));
        when(settingRepository.save(any(QueryGuardConnectionSetting.class)))
                .thenAnswer(inv -> stored = inv.getArgument(0));
        when(userRepository.findLive(any()))
                .thenAnswer(inv -> Optional.of(User.builder().userId(inv.getArgument(0)).userNm("u").build()));
    }

    private void safePool(long count) {
        when(sqlRepository.countByDbConnectionIdAndState(CONN_ID, QueryGuardSqlState.SAFE))
                .thenReturn(count);
    }

    @Test
    @DisplayName("pool 을 최소 건수 위로 올린 사람이 담당자가 된다")
    void whoeverCrossesTheThresholdBecomesTheOperator() {
        safePool(MIN_POOL);

        operator.observeCrossing(CONN_ID, false, "seeder");

        assertThat(operator.operatorOf(CONN_ID)).isEqualTo("seeder");
    }

    @Test
    @DisplayName("이미 넘어 있던 pool 에 더 넣은 사람은 담당자가 아니다")
    void addingToAnAlreadyMaturePoolChangesNothing() {
        safePool(MIN_POOL + 1);

        operator.observeCrossing(CONN_ID, true, "latecomer");

        verify(settingRepository, never()).save(any());
    }

    @Test
    @DisplayName("아직 못 넘겼으면 담당자도 없다 — 그 연결의 실측은 돌지 않는다")
    void notYetCrossedLeavesTheSeatEmpty() {
        safePool(MIN_POOL - 1);

        operator.observeCrossing(CONN_ID, false, "seeder");

        assertThat(operator.operatorOf(CONN_ID)).isNull();
        assertThat(operator.rejectionFor(CONN_ID)).isNotNull();
    }

    @Test
    @DisplayName("내려갔다 다시 넘으면 그때 넘긴 사람으로 바뀐다")
    void recrossingReplacesTheOperator() {
        safePool(MIN_POOL);
        operator.observeCrossing(CONN_ID, false, "seeder");

        // 강등으로 내려갔다가(= 그 사이 mature 가 아니었다) 다른 사람이 다시 넘긴다.
        operator.observeCrossing(CONN_ID, false, "second");

        assertThat(operator.operatorOf(CONN_ID)).isEqualTo("second");
    }
}
