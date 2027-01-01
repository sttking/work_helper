package com.daquv.quvi.service.signal;

import com.daquv.quvi.entity.SignalEvent;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.entity.SignalPolarity;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

/**
 * {@link SignalEvent} 를 해석하는 단 하나의 자리 — 무엇이 몇 점인가.
 *
 * <p>invariant: 여기서 상태를 바꾸지 않는다. 이 클래스는 읽기만 한다.
 *
 * <p>가중치가 신호 종류가 아니라 여기 사는 이유: 튜닝값이고 결정이라, 사건의 성질처럼 보이면
 * 이미 적힌 옛 행의 의미가 튜닝 때마다 소급해서 달라진 것처럼 읽힌다.
 */
@Component
public class SignalPolicy {

    // 사용자가 자기 일을 하다 남긴 종류만 싣는다. OPERATOR_* 는 은퇴라 빠져 있다 — 검수자의 판정은 신호가 아니다.
    private static final Map<SignalKind, Integer> WEIGHTS = new EnumMap<>(Map.of(
            SignalKind.SAVED_SQL, 2,
            SignalKind.SAVED_SQL_EDITED, 2,
            SignalKind.REPORT_DATASET, 2,
            SignalKind.REPORT_DATASET_EDITED, 2));

    /** 표에 없는 종류는 0 — 은퇴가 이 형태다(값을 지우지 않고 세지 않는다). */
    public int weightOf(SignalKind kind) {
        return WEIGHTS.getOrDefault(kind, 0);
    }

    /**
     * 한 부호의 점수. <b>정렬 키이지 분류가 아니다</b> — 부호가 다른 사건은 서로를 상쇄하지
     * 않으므로 부호마다 따로 부른다.
     */
    public int scoreOf(Collection<SignalEvent> events, SignalPolarity polarity) {
        return events.stream()
                .filter(e -> e.getKind().polarity() == polarity)
                .mapToInt(e -> weightOf(e.getKind()))
                .sum();
    }
}
