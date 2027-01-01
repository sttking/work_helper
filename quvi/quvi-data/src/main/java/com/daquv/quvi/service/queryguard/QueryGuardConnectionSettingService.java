package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardConnectionSettingRepository;
import com.daquv.quvi.entity.QueryGuardConnectionSetting;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;

/**
 * DbSource 별 게이트 <b>차단 기준</b>의 조회·저장 — 운영 UI(풀 탭)가 유일한 소비자다.
 *
 * <p>{@link QueryGuardSettingsResolver} 가 읽기(DbSource 별 설정 → 공통 기본값)를 담당하고 여기가 쓰기를
 * 담당한다. 둘을 한 클래스에 두지 않은 이유: resolver 는 게이트 판정 경로에서 매 판정 호출되는
 * 읽기 전용 컴포넌트이고, 여기는 운영자 요청당 한 번 호출되는 변경 경로다. 같은 행을 만지지만
 * 호출 빈도·트랜잭션 성격·실패 시 의미가 전부 다르다.</p>
 *
 * <p><b>왜 저장 즉시 반영되나</b>: resolver 는 DbSource 별 설정을 캐시하지 않고 판정마다 PK 조회한다.
 * 그 결정의 근거가 바로 이 화면이다 — 캐시를 두면 "운영자가 바꾼 차단 기준이 반영되지 않는" 조용한
 * 오류가 생긴다(resolver javadoc). 따라서 여기서 save 가 끝나면 다음 판정부터 새 값이다.</p>
 *
 * <p><b>부분 업데이트인 이유</b>: {@code quvi_yaja_connection_setting} 한 행에 야간 사이클 참여
 * 여부({@code enabled}, TUI {@code /db} 가 씀)와 차단 기준이 함께 있다. 엔티티를 통째로 만들어 save
 * 하면 서로의 값을 지운다. 그래서 body 에 <b>키가 있을 때만</b> 그 컬럼을 건드린다 —
 * {@code null} 은 "미변경"이 아니라 <b>DbSource 별 설정 해제</b>(공통 기본값으로 되돌림)다. 두 의미를
 * 값 하나로 구분할 수 없어서 키의 유무가 그 축을 따로 담당한다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardConnectionSettingService {

    static final String KEY_THRESHOLD = "similarityBlockThreshold";
    static final String KEY_MIN_SAFE_POOL_SIZE = "minSafePoolSize";

    private final QueryGuardConnectionSettingRepository settingRepository;
    private final DbSourceRepository dbConnectionRepository;
    private final QueryGuardSettingsResolver settingsResolver;
    private final QueryGuardMeasurementOperator measurementOperator;

    /**
     * 이 DbSource 의 유효 차단 기준 + DbSource 별 설정 여부 + 공통 기본값.
     *
     * <p>"유효값"과 "DbSource 별 설정 여부"를 함께 내는 이유: 화면이 같은 0.5 를 보여주더라도 그것이
     * 이 DbSource 에 <b>박아둔</b> 값인지 공통 기본값이 흘러온 값인지에 따라 운영자가 할 일이 다르다
     * (모델 교체 시 recalibrate 대상인지 여부).</p>
     */
    @Transactional(readOnly = true)
    public Map<String, Object> view(Long dbConnectionId) {
        requireConnection(dbConnectionId);
        QueryGuardConnectionSetting ov = settingRepository.findById(dbConnectionId).orElse(null);

        Double thresholdOverride = ov != null ? ov.getSimilarityBlockThreshold() : null;
        // resolver 는 음수 minSafePoolSize 를 미설정으로 취급한다 — 화면이 resolver 와 다른 답을
        // 내지 않도록 같은 판정을 여기서도 한다.
        Integer minPoolOverride = ov != null && ov.getMinSafePoolSize() != null && ov.getMinSafePoolSize() >= 0
                ? ov.getMinSafePoolSize() : null;

        double globalThreshold = settingsResolver.similarityBlockThreshold();
        int globalMinPool = settingsResolver.minSafePoolSize();

        Map<String, Object> m = new HashMap<>();
        m.put("dbConnectionId", dbConnectionId);
        m.put(KEY_THRESHOLD, thresholdOverride != null ? thresholdOverride : globalThreshold);
        m.put("similarityBlockThresholdOverridden", thresholdOverride != null);
        m.put(KEY_MIN_SAFE_POOL_SIZE, minPoolOverride != null ? minPoolOverride : globalMinPool);
        m.put("minSafePoolSizeOverridden", minPoolOverride != null);

        Map<String, Object> defaults = new HashMap<>();
        defaults.put(KEY_THRESHOLD, globalThreshold);
        defaults.put(KEY_MIN_SAFE_POOL_SIZE, globalMinPool);
        m.put("defaults", defaults);
        return m;
    }

    /**
     * 차단 기준 저장. body 에 있는 키만 반영하고, 값 {@code null} 은 DbSource 별 설정 해제다.
     * 반환은 저장 후 상태({@link #view}) — 화면이 저장 직후 다시 GET 하지 않아도 되게.
     *
     * <p>행이 없으면 만든다. 지우지는 않는다 — 두 항목을 모두 해제해도 같은 행의 {@code enabled}
     * 가 살아 있을 수 있으므로 행 삭제는 그 스위치를 함께 날린다.</p>
     */
    @Transactional
    public Map<String, Object> update(Long dbConnectionId, Map<String, Object> body) {
        requireConnection(dbConnectionId);
        Map<String, Object> in = body != null ? body : Map.of();
        // 임계를 내리는 것만으로도 pool 이 그 위로 올라온다 — 그 길을 빼면 임계를 내려 게이트를 켠
        // 사람이 담당자가 되지 않는다(주입과 같은 판정을 거친다).
        boolean wasMature = measurementOperator.mature(dbConnectionId);

        QueryGuardConnectionSetting setting = settingRepository.findById(dbConnectionId)
                .orElseGet(() -> QueryGuardConnectionSetting.builder()
                        .dbConnectionId(dbConnectionId)
                        .build());

        if (in.containsKey(KEY_THRESHOLD)) {
            setting.setSimilarityBlockThreshold(parseThreshold(in.get(KEY_THRESHOLD)));
        }
        if (in.containsKey(KEY_MIN_SAFE_POOL_SIZE)) {
            setting.setMinSafePoolSize(parseMinSafePoolSize(in.get(KEY_MIN_SAFE_POOL_SIZE)));
        }
        settingRepository.save(setting);
        measurementOperator.observeCrossing(dbConnectionId, wasMature, AuthContext.getCurrentUserIdOrNull());

        log.info("Query Guard 연결 설정 저장 — connId={} threshold={} minSafePoolSize={}",
                dbConnectionId, setting.getSimilarityBlockThreshold(), setting.getMinSafePoolSize());
        return view(dbConnectionId);
    }

    /**
     * 부모 실재 검증 — 참조무결성은 app 이 단일 소유하므로 FK 없는 배포에서도
     * 고아 설정 행이 생기지 않게 여기서 막는다.
     */
    private void requireConnection(Long dbConnectionId) {
        if (dbConnectionId == null || !dbConnectionRepository.existsById(dbConnectionId)) {
            throw new IllegalArgumentException("존재하지 않는 db_connection: " + dbConnectionId);
        }
    }

    /** 유사도 점수는 0~1 정규화 스케일이라 그 밖의 값은 "절대 차단"/"절대 통과"로 굳는 사고다. */
    private static Double parseThreshold(Object raw) {
        if (raw == null) return null;
        if (!(raw instanceof Number n)) {
            throw new IllegalArgumentException(KEY_THRESHOLD + " 는 숫자여야 합니다");
        }
        double v = n.doubleValue();
        if (v < 0.0d || v > 1.0d) {
            throw new IllegalArgumentException(KEY_THRESHOLD + " 는 0~1 범위여야 합니다: " + v);
        }
        return v;
    }

    /** 0 은 유효값(최소 건수 확인 비활성 — 이웃이 하나라도 있으면 즉시 판정). 음수만 거절. */
    private static Integer parseMinSafePoolSize(Object raw) {
        if (raw == null) return null;
        if (!(raw instanceof Number n)) {
            throw new IllegalArgumentException(KEY_MIN_SAFE_POOL_SIZE + " 는 숫자여야 합니다");
        }
        int v = n.intValue();
        if (v < 0) {
            throw new IllegalArgumentException(KEY_MIN_SAFE_POOL_SIZE + " 는 0 이상이어야 합니다: " + v);
        }
        return v;
    }
}
