package com.daquv.quviagent.areas;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.daquv.quviagent.relay.CardSecrets;

/**
 * 화면이 쓰는 설정 한 칸 묶음 — 읽기와 카드로 쓰는 쓰기를 같은 서비스 위에 얹는다.
 *
 * <p>불변식: {@link #apply} 는 화면의 컨트롤러가 부르는 서비스를 부른다 — 같은 일에 두 길이 없다. 읽을 수 있는지·쓸 수 있는지는 화면과 같은
 * 판정이다({@link #mayRead}·{@link #mayEdit} 가 화면의 문과 같은 서비스를 부른다). 두 번째 승인자나 다시 로그인하는 단계를 더하지 않는다.
 *
 * <p>계약: 모든 메서드는 {@code person}(그 턴을 연 계정)의 권한으로만 읽고 쓴다. {@link #plan} 은 아무것도 쓰지 않는다. 읽은 값과
 * 거절 문장에 비밀 칸의 값이 없다.
 */
public interface SettingArea {

    String name();

    SettingBundle bundle();

    /** 영어 한 줄 — 영역 목록에 나온다. */
    String summary();

    /** 화면에서의 이름 — 거절 문장에 쓴다. */
    String screen();

    boolean mayRead(String person);

    boolean mayEdit(String person);

    /** 역할은 맞는데 다른 까닭으로 이 사람에게 닫혀 있으면 그 까닭과 푸는 길, 영어 한 문장. 비면 역할이 까닭이다. */
    default Optional<String> closedBecause(String person) {
        return Optional.empty();
    }

    /**
     * 쓰기를 여는 문이 System Admin 이나 Access Admin 이면 감사에 남는 그 문의 이름({@code role:<역할>}, 권한으로도 열리는 문이면 그 권한) —
     * 화면의 문이 남기는 이름과 같다. 비면 이 문의 거절은 도구가 남기지 않는다.
     */
    default Optional<String> editGate() {
        return Optional.empty();
    }

    /** {@link #editGate} 와 같되 읽기를 여는 문의 이름. */
    default Optional<String> readGate() {
        return editGate();
    }

    /** {@link SettingEdit#OPS} 의 부분집합. */
    Set<String> ops();

    List<SettingField> fields();

    /** 지금 값 — 비밀은 있다/없다 로만 낸다. */
    Object read(String person);

    /** 한 건의 지금 값(영역이 낼 수 있을 때). */
    default Object detail(String person, String id) {
        throw SettingRefusal.invalid("this area has no per-item detail");
    }

    /** 편집이 일으킬 변화를 계산한다. 쓰지 않는다. 받을 수 없으면 {@link SettingRefusal}. */
    SettingPlan plan(String person, SettingEdit edit);

    /**
     * 이 편집을 카드로 묻는가. 그 사람 자신에게만 걸린 것을 좁히는 편집만 묻지 않고 곧바로 쓴다(BND-I9) — 비밀 칸이 있으면 이 답과 상관없이 묻는다.
     */
    default boolean asks(String person, SettingEdit edit) {
        return true;
    }

    /**
     * {@code test} — 저장하지 않고 값을 시험한다(화면의 시험 단추와 같다). 카드 없이 곧바로 돈다. 시험할 것이 없는 영역은 거절한다.
     */
    default Object test(String person, SettingEdit edit) {
        throw SettingRefusal.invalid("this area has nothing to test");
    }

    /** 사람이 카드를 누른 뒤에, 묻지 않는 편집({@link #asks})이면 곧바로 부른다. 결과 값에 비밀이 없다. */
    Object apply(String person, SettingEdit edit, CardSecrets secrets);
}
