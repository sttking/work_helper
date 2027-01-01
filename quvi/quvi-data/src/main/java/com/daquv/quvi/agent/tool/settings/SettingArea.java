package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.config.security.QuviRole;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 설정 도구 한 쌍({@link #bundle})이 다루는 화면 하나 — 그 화면의 service 를 그 화면과 같은 역할 판정으로 부른다. 쓰기는 확인 카드를
 * 누른 사람의 호출에서만 {@link #apply} 에 닿고, 그 전의 {@link #plan} 은 아무것도 쓰지 않는다.
 *
 * <p>함정: 카드를 누르는 사람에게 그 화면의 저장이 묻는 것 밖의 것(두 번째 승인자, 다시 로그인)을 더 묻지 않는다 — 같은 일을
 * 문마다 다르게 재게 된다. 권한 설정과 agent 를 둘러싼 울타리도 다른 영역과 같다 — 사람·역할을 바꾸는 영역에도 카드를 누르는
 * 사람의 역할 말고 다른 문을 더하지 않는다.
 */
public interface SettingArea extends SettingTests {

    Set<QuviRole> ADMINS = Collections.unmodifiableSet(EnumSet.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN));
    Set<QuviRole> SYSTEM_ADMINS = Collections.unmodifiableSet(EnumSet.of(QuviRole.SYSTEM_ADMIN));

    /** 도구 인자의 {@code area} 값 — seed 의 enum 과 같은 이름이다. */
    String name();

    // 함정: 바꾼 이름의 옛 값 — 대화에 남은 카드와 옛 Audit Log 줄이 그 이름을 들고 있어, 빼면 남은 카드가 적용되지 않는다.
    default Set<String> formerNames() {
        return Set.of();
    }

    /** 이 영역을 맡는 도구 한 쌍 — 그 화면이 선 사이드바 묶음이다. */
    default SettingBundle bundle() {
        return SettingBundle.RESOURCES;
    }

    /** 영역 목록에 서는 영어 한 줄 — 무엇이 여기서 바뀌는지. */
    String summary();

    /** 카드를 그릴 화면이 없는 표면에 하는 말 속의 화면 이름(영어). */
    String screen();

    /** 이 배포에서 그 기능이 켜졌는가 — 꺼졌으면 영역 목록에도 서지 않고 부르면 거절된다. 화면이 라우트째 없는 것과 같다. */
    default boolean enabled() {
        return true;
    }

    /** 읽는 사람 — 그 화면을 여는 역할과 같다. 펼친 역할({@link QuviRole#expand})로 잰다. */
    default Set<QuviRole> readers() {
        return ADMINS;
    }

    /**
     * 카드를 누를 수 있는 사람 — 그 화면의 저장과 같다. {@link #onBranch} 영역은 여기에 더해 Semantic Layer 단계도 있어야 한다.
     * 영역 안에서 더 좁은 칸은 {@link #plan}·{@link #apply} 가 잰다.
     */
    default Set<QuviRole> editors() {
        return ADMINS;
    }

    @Override
    default Set<QuviRole> testers() {
        return editors();
    }

    /**
     * 이 영역의 값이 Version 의 값인가 — 그러면 main 위의 대화는 카드를 세우지 않고 Branch 를 열라는 거절을 받고, 쓰기는 대화의
     * Branch 에 간다. 저장 service 의 VersionWriteGuard 가 다시 잰다.
     */
    default boolean onBranch() {
        return false;
    }

    /** 이 영역이 받는 op — {@link SettingEdit#OPS} 의 부분집합. */
    Set<String> ops();

    /** 쓰는 칸. 비밀 칸({@link SettingField#secret()})은 값 대신 표식만 받고 읽기에도 값이 실리지 않는다. */
    List<SettingField> fields();

    /** 화면이 보이는 지금 값 — 행이면 {@link SettingEdit#id()} 로 쓰는 id 를 싣는다. 비밀 값은 싣지 않는다. */
    Object read(SettingScope scope);

    /**
     * 목록이 줄여 보이는 행 하나의 전부 — 이력, 찾은 tool, 쓰는 곳처럼 화면이 그 행을 열어야 보이는 것.
     *
     * @param id 설정 읽기 가 이 영역에서 돌려준 행 id
     * @throws SettingRefusal 행 상세가 없는 영역이거나 없는 id
     */
    default Object detail(SettingScope scope, String id) {
        throw SettingRefusal.invalid(name() + " has no row detail; read it without id.");
    }

    /**
     * 거절될 것을 미리 거절하고 카드가 보일 바뀜을 센다. 아무것도 쓰지 않는다.
     *
     * @throws SettingRefusal 화면이 거절할 요청 — 까닭과, 서버가 아는 맞는 값을 싣는다
     */
    SettingPlan plan(SettingScope scope, SettingEdit edit);

    /**
     * 카드를 누른 사람으로 화면의 저장과 같은 service 를 부른다.
     *
     * @param secrets 카드의 비밀 칸 이름 → 사람이 넣은 값. 비밀 칸이 없으면 빈 map. 반환·예외 문장에 담지 않는다
     * @return agent 에게 돌아갈 저장 결과 — 비밀 값은 싣지 않는다
     */
    Object apply(SettingScope scope, SettingEdit edit, Map<String, String> secrets);
}
