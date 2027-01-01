package com.daquv.quvi.dto.report;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 한 보고서의 자동 갱신 정책과 실행 상태. {@code quvi_report_auto_refresh} 의 한 행으로 산다 —
 * 행이 없으면 이 객체의 기본값(꺼짐)이다.
 *
 * <p><b>스케줄과 워터마크는 배타 모드가 아니라 직교한다</b>: {@code intervalSec} 이 <i>언제 확인하나</i>
 * 이고 probe 가 <i>확인해서 뭘 하나</i>다. probe 가 없으면 주기마다 무조건 갱신하고, 있으면 probe 값이
 * 직전과 달라졌을 때만 갱신한다. 모드 필드를 따로 두면 "워터마크 모드는 얼마나 자주 확인하나"가
 * 갈 곳이 없어진다.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ReportRefreshPolicy {

    private boolean enabled;

    /**
     * 확인 주기(초). null 이면 소스 정책의 하한을 그대로 쓴다. 실제 적용값은 언제나
     * 소스 하한으로 clamp 되므로(사용자가 고른 값이 곧 적용값이 아니다) 화면은 둘을 같이 보여야 한다.
     *
     * <p>{@link #cron} 이 있으면 이 값은 무시된다 — 둘은 같은 축(언제 확인하나)의 두 표현이라
     * 동시에 성립하지 않는다.
     */
    private Integer intervalSec;

    /**
     * Spring 6-field cron. "매일 06:10"·"매주 월요일"·"매월 1일"처럼 <b>벽시계에 붙은</b> 시점은
     * 주기로 표현되지 않아서 이 축이 따로 있다(주기는 "마지막 확인 이후 N초"라 시각이 흐른다).
     *
     * <p>있으면 {@link #intervalSec} 을 이긴다. 단 소스 하한은 cron 위에도 걸린다 — 1분 cron 을
     * 넣어도 하한이 5분이면 5분에 한 번만 돈다.
     */
    private String cron;

    /**
     * 감시 대상 목록. 비어 있으면 워터마크 없이 스케줄마다 무조건 갱신한다.
     *
     * <p><b>여럿인 것이 기본이다</b> — 한 보고서가 테이블 셋을 읽는데 하나만 감시하면 나머지 둘만
     * 바뀐 회차를 통째로 놓치고, 그 누락은 "가끔 안 갱신된다"로만 보여 원인을 못 찾는다. 각 대상은
     * 자기 쿼리 하나로 따로 측정되고(방언 중립을 위해 {@code UNION ALL} 로 안 묶는다), 하나라도
     * 값이 달라지면 갱신한다.
     */
    private List<WatermarkTarget> probes = new ArrayList<>();

    /**
     * 직전 확인에서 읽은 워터마크 — <b>대상 전부를 이어 붙인</b> 불투명 문자열이다. 비교에만 쓰고
     * 의미를 파싱하지 말 것. 대상 목록이 바뀌면 이 값은 비교 대상이 아니므로 함께 지운다.
     */
    private String lastProbeValue;

    private LocalDateTime lastCheckedAt;

    private LocalDateTime lastRefreshedAt;

    /**
     * 연속 실패 횟수. 성공하면 0 으로 돌아간다. 실행 실패는 일시적일 수 있어 한 번으로 멈추지
     * 않지만, 영구 실패(틀린 테이블 이름 등)를 무한 재시도하면 같은 경고가 주기마다 쌓이고
     * <b>같은 소스의 다른 보고서가 동시성 슬롯을 못 잡는다</b>.
     */
    private int consecutiveFailures;

    /**
     * 마지막 실패의 사유. 자동 정지({@link #suspendedReason})는 다섯 번째 실패에야 붙으므로 그때까지
     * 화면이 보여 줄 것이 없다 — 첫 실패부터 "지금 실패하고 있고 이유는 이것" 을 말할 수 있어야
     * 사용자가 정지되기 전에 고친다.
     */
    private String lastErrorReason;

    /**
     * 자동 갱신이 스스로 멈춘 이유. non-null 이면 {@code enabled} 와 무관하게 tick 이 건너뛴다 —
     * 사용자가 화면에서 사유를 보고 고친 뒤 다시 켜야 풀린다. 조용히 꺼지면 "켰는데 왜 안 도나"가 된다.
     */
    private String suspendedReason;

    /** 워터마크 비교가 가능한가 — 쓸 수 있는 대상이 하나라도 있으면. */
    public boolean hasProbe() {
        return !usableProbes().isEmpty();
    }

    /** 저장 포맷이 관대해서(null 요소·빈 table) 소비자마다 거르지 않도록 여기서 한 번 걸러 낸다. */
    public List<WatermarkTarget> usableProbes() {
        if (probes == null) return List.of();
        List<WatermarkTarget> out = new ArrayList<>();
        for (WatermarkTarget t : probes) {
            if (t != null && t.isUsable()) out.add(t);
        }
        return out;
    }

    /** 감시 대상의 이름만. 지문이 <b>어느 목록</b>에 대해 잰 값인지 비교하는 자리가 여럿이라 여기 둔다. */
    public List<String> probeTables() {
        List<WatermarkTarget> usable = usableProbes();
        List<String> out = new ArrayList<>(usable.size());
        for (WatermarkTarget t : usable) out.add(t.getTable());
        return out;
    }

    public boolean isSuspended() {
        return suspendedReason != null && !suspendedReason.isBlank();
    }
}
