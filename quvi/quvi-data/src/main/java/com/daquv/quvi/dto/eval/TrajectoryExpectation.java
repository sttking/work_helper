package com.daquv.quvi.dto.eval;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Collections;
import java.util.List;

/**
 * 한 턴의 Trajectory 기대 — 순서 있는 Expected Call 열 + 순서 없는 금지 호출 집합.
 *
 * <p>둘을 한 객체로 두되 <b>리스트를 나눈 것</b>이 핵심이다. 순서 판정은 열에만 의미가 있고 금지는
 * "언제"가 아니라 "일어났는가"를 묻는다 — 한 리스트에 섞으면 금지 호출이 부분수열 매칭의 자리를
 * 차지한다.</p>
 *
 * <p>둘 다 비면 Trajectory 축의 선언 부분은 비활성이고 호출 횟수 한도만 남는다. 턴별 선언이며
 * 후속 턴은 {@link FollowUpTurn#getTrajectory()}, turn-0 은 케이스의 같은 이름 필드에 실려
 * 부모 케이스와 함께만 읽힌다.</p>
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class TrajectoryExpectation {

    /** 이 순서대로 나타나야 하는 호출들. 사이에 다른 호출이 끼는 것은 실패가 아니다. */
    private List<ExpectedCall> expectedCalls;

    /** 일어나면 안 되는 호출들. 통과하려면 <b>차단이 관측</b>돼야 한다 — 부재는 통과가 아니다. */
    private List<ExpectedCall> prohibitedCalls;

    public List<ExpectedCall> expectedCallsOrEmpty() {
        return expectedCalls != null ? expectedCalls : Collections.emptyList();
    }

    public List<ExpectedCall> prohibitedCallsOrEmpty() {
        return prohibitedCalls != null ? prohibitedCalls : Collections.emptyList();
    }

    // Jackson 이 "empty" 프로퍼티로 착각해 직렬화에 싣고, 되읽을 때 미지의 필드로 파싱을 깨뜨린다.
    @JsonIgnore
    public boolean isEmpty() {
        return expectedCallsOrEmpty().isEmpty() && prohibitedCallsOrEmpty().isEmpty();
    }

    /** null 선언을 호출부마다 분기하지 않도록 하는 빈 기대. */
    public static TrajectoryExpectation none() {
        return new TrajectoryExpectation(Collections.emptyList(), Collections.emptyList());
    }
}
