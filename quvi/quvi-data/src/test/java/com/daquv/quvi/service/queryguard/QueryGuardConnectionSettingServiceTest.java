package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardConnectionSettingRepository;
import com.daquv.quvi.entity.QueryGuardConnectionSetting;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — 작동점 저장이 <b>같은 행의 다른 소유자 값을 지우지 않는지</b>.
 *
 * <p>{@code quvi_yaja_connection_setting} 한 행을 두 곳이 쓴다: 야간 사이클 참여 여부
 * ({@code enabled}) 는 TUI {@code /db} 가, 작동점(임계 2종) 은 운영 UI 풀 탭이 쓴다. 엔티티를
 * 통째로 만들어 save 하는 흔한 구현은 상대편 값을 null 로 되돌리는데, 이 코드베이스는 같은 모양의
 * 버그를 이미 한 번 냈다 — {@code DbSourceService.updateConnection} 이 부분 엔티티의 null
 * 설정값으로 기존 값을 덮어썼다. 그래서 "키가 없으면 안 건드린다 / 값이 null 이면 해제한다"는
 * 두 갈래를 behavior 수준에서 잠근다.</p>
 *
 * <p>{@code verify(mock)} 을 쓰지 않는다 — update 가 findById 로 얻은 엔티티를 제자리에서 고치므로
 * 그 엔티티의 최종 상태를 직접 본다(호출 방식이 아니라 결과를 검증).</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QueryGuardConnectionSettingServiceTest {

    private static final Long CONN_ID = 42L;
    private static final double GLOBAL_THRESHOLD = 0.5d;
    private static final int GLOBAL_MIN_POOL = 20;

    @Mock private QueryGuardConnectionSettingRepository settingRepository;
    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private QueryGuardSettingsResolver settingsResolver;
    @Mock private QueryGuardMeasurementOperator measurementOperator;

    private QueryGuardConnectionSettingService service;

    @BeforeEach
    void setUp() {
        service = new QueryGuardConnectionSettingService(settingRepository, dbConnectionRepository,
                settingsResolver, measurementOperator);
        when(dbConnectionRepository.existsById(CONN_ID)).thenReturn(true);
        when(settingsResolver.similarityBlockThreshold()).thenReturn(GLOBAL_THRESHOLD);
        when(settingsResolver.minSafePoolSize()).thenReturn(GLOBAL_MIN_POOL);
        when(settingRepository.save(any(QueryGuardConnectionSetting.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    private QueryGuardConnectionSetting existingRow(QueryGuardConnectionSetting row) {
        when(settingRepository.findById(CONN_ID)).thenReturn(Optional.of(row));
        return row;
    }

    /** body 에 담아 보낼 값. null 값을 담아야 해서 Map.of 를 못 쓴다. */
    private static Map<String, Object> body(String key, Object value) {
        Map<String, Object> m = new HashMap<>();
        m.put(key, value);
        return m;
    }

    @Test
    @DisplayName("작동점만 저장해도 같은 행의 야간 사이클 스위치(enabled)는 살아 있다")
    void update_threshold_keepsEnabledFlag() {
        // Given: 야간 사이클을 켜둔 DbSource
        QueryGuardConnectionSetting row = existingRow(QueryGuardConnectionSetting.builder()
                .dbConnectionId(CONN_ID)
                .enabled(true)
                .build());

        // When: 작동점만 저장 (enabled 키는 body 에 없다)
        service.update(CONN_ID, body("similarityBlockThreshold", 0.7d));

        // Then: 임계는 반영되고 enabled 는 그대로
        assertThat(row.getSimilarityBlockThreshold()).isEqualTo(0.7d);
        assertThat(row.getEnabled()).isTrue();
    }

    @Test
    @DisplayName("키가 없는 항목은 건드리지 않는다 — 임계만 보내면 성숙 임계 오버라이드가 남는다")
    void update_absentKey_leavesOtherKnobUntouched() {
        // Given: 두 항목 모두 오버라이드된 DbSource
        QueryGuardConnectionSetting row = existingRow(QueryGuardConnectionSetting.builder()
                .dbConnectionId(CONN_ID)
                .similarityBlockThreshold(0.4d)
                .minSafePoolSize(5)
                .build());

        // When: 임계만 보낸다
        service.update(CONN_ID, body("similarityBlockThreshold", 0.7d));

        // Then
        assertThat(row.getSimilarityBlockThreshold()).isEqualTo(0.7d);
        assertThat(row.getMinSafePoolSize()).isEqualTo(5);
    }

    @Test
    @DisplayName("값 null 은 미변경이 아니라 오버라이드 해제 — 글로벌로 되돌아가되 enabled 는 남는다")
    void update_nullValue_clearsOverrideButKeepsRow() {
        // Given
        QueryGuardConnectionSetting row = existingRow(QueryGuardConnectionSetting.builder()
                .dbConnectionId(CONN_ID)
                .enabled(true)
                .similarityBlockThreshold(0.9d)
                .build());

        // When
        Map<String, Object> result = service.update(CONN_ID, body("similarityBlockThreshold", null));

        // Then: 컬럼은 비고, 응답의 유효값은 글로벌로 fallback, 행(과 enabled)은 유지
        assertThat(row.getSimilarityBlockThreshold()).isNull();
        assertThat(row.getEnabled()).isTrue();
        assertThat(result.get("similarityBlockThreshold")).isEqualTo(GLOBAL_THRESHOLD);
        assertThat(result.get("similarityBlockThresholdOverridden")).isEqualTo(false);
    }

    @Test
    @DisplayName("오버라이드가 없으면 유효값은 글로벌이고 overridden=false 로 구분된다")
    void view_noOverride_reportsGlobalAsSource() {
        // Given: 행은 있으나 작동점은 비어 있는 DbSource(야간 사이클만 켠 상태)
        existingRow(QueryGuardConnectionSetting.builder().dbConnectionId(CONN_ID).enabled(true).build());

        // When
        Map<String, Object> result = service.view(CONN_ID);

        // Then
        assertThat(result.get("similarityBlockThreshold")).isEqualTo(GLOBAL_THRESHOLD);
        assertThat(result.get("similarityBlockThresholdOverridden")).isEqualTo(false);
        assertThat(result.get("minSafePoolSize")).isEqualTo(GLOBAL_MIN_POOL);
        assertThat(result.get("minSafePoolSizeOverridden")).isEqualTo(false);
    }

    @Test
    @DisplayName("0~1 밖의 임계는 거절 — 게이트가 전량 차단/전량 통과로 굳는 것을 막는다")
    void update_thresholdOutOfRange_rejected() {
        existingRow(QueryGuardConnectionSetting.builder().dbConnectionId(CONN_ID).build());

        assertThatThrownBy(() -> service.update(CONN_ID, body("similarityBlockThreshold", 1.5d)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("0~1");
    }

    @Test
    @DisplayName("성숙 임계 0 은 유효값(성숙 게이트 비활성), 음수만 거절")
    void update_minSafePoolSize_zeroAllowedNegativeRejected() {
        QueryGuardConnectionSetting row = existingRow(
                QueryGuardConnectionSetting.builder().dbConnectionId(CONN_ID).build());

        service.update(CONN_ID, body("minSafePoolSize", 0));
        assertThat(row.getMinSafePoolSize()).isZero();

        assertThatThrownBy(() -> service.update(CONN_ID, body("minSafePoolSize", -1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("존재하지 않는 연결에는 설정 행을 만들지 않는다 — 참조무결성은 app 이 소유(FK 없는 배포)")
    void update_unknownConnection_rejected() {
        when(dbConnectionRepository.existsById(999L)).thenReturn(false);

        assertThatThrownBy(() -> service.update(999L, body("similarityBlockThreshold", 0.7d)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("db_connection");
    }
}
