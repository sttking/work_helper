package com.daquv.quvi.service.queryguard;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.repository.QueryGuardConnectionSettingRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.entity.QueryGuardConnectionSetting;
import com.daquv.quvi.entity.QueryGuardSqlState;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 이 연결의 실측이 누구 권한으로 도는가 — <b>고르는 값이 아니라 관측</b>이다.
 *
 * <p>담당자는 safe pool 을 차단 시작 최소 건수 위로 올린 사람이다. 게이트가 실제로 막기 시작하는
 * 조건 자체가 사람이 누르는 스위치가 아니라 pool 이 그 수를 넘는 것이므로, "이 게이트를 작동하게
 * 만든 사람" 이라는 사실이 이미 있다. 화면에 칸을 만들면 그 칸은 아무 사실도 안 딛고 선다.
 *
 * <p><b>넘기는 길은 둘이고 둘 다 이 자리를 지난다</b> — 사람이 SQL 을 주입해 pool 이 자라는 길과,
 * 최소 건수를 내려 임계가 내려오는 길. 후자를 빼면 임계를 낮춰 게이트를 켠 사람이 담당자가 되지
 * 않는다.
 *
 * <p>⚠️ 넘긴 순간마다 <b>덮어쓴다</b>. 담당자는 선언한 값이 아니라 *지금 이 pool 을 그 상태로 만든
 * 사람* 이라는 사실의 이름이라, 그 사실이 바뀌면 이름도 따라간다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardMeasurementOperator {

    private final QueryGuardConnectionSettingRepository settingRepository;
    private final QueryGuardSqlRepository sqlRepository;
    private final QueryGuardSettingsResolver settingsResolver;
    private final DesignatedOperator designatedOperator;

    /** 지금 pool 이 차단 시작 최소 건수를 넘었는가 — 담당자가 정해지는 조건 그 자체다. */
    @Transactional(readOnly = true)
    public boolean mature(long dbConnectionId) {
        int minSize = settingsResolver.minSafePoolSizeFor(dbConnectionId);
        return sqlRepository.countByDbConnectionIdAndState(dbConnectionId, QueryGuardSqlState.SAFE) >= minSize;
    }

    /**
     * 주입·임계 조정 뒤에 부른다 — 그 행위가 pool 을 임계 위로 <b>넘긴</b> 것이면 넘긴 사람이
     * 담당자가 된다.
     *
     * @param wasMature 그 행위 <b>전</b>의 통과 여부. 호출자가 먼저 재 두어야 한다 — 사후에는 넘긴
     *                  것과 이미 넘어 있던 것이 같은 모양이다
     */
    @Transactional
    public void observeCrossing(long dbConnectionId, boolean wasMature, String userId) {
        if (wasMature || userId == null || userId.isBlank() || !mature(dbConnectionId)) {
            return;
        }
        QueryGuardConnectionSetting setting = settingRepository.findById(dbConnectionId)
                .orElseGet(() -> QueryGuardConnectionSetting.builder()
                        .dbConnectionId(dbConnectionId)
                        .build());
        setting.setMeasurementOperatorUserId(userId);
        settingRepository.save(setting);
        log.info("Query Guard 실측 담당자 — connId={} operator={} (safe pool 이 차단 시작 최소 건수를 넘었다)",
                dbConnectionId, userId);
    }

    /** 담당자. 정해지지 않았으면 null — 그 연결의 실측은 돌지 않는다. */
    @Transactional(readOnly = true)
    public String operatorOf(long dbConnectionId) {
        return settingRepository.findById(dbConnectionId)
                .map(QueryGuardConnectionSetting::getMeasurementOperatorUserId)
                .orElse(null);
    }

    /**
     * @return 실측이 멈출 사유. 담당자가 유효하면 {@code null}
     */
    @Transactional(readOnly = true)
    public String rejectionFor(long dbConnectionId) {
        return designatedOperator.rejectionFor(operatorOf(dbConnectionId));
    }
}
