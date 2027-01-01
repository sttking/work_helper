package com.daquv.quvi.agent.tool;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.agent.tool.dto.EditSettingAreasArgs;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.config.security.QuviRole;

/**
 * 설정 영역 화면의 기록(설정 읽기 의 view)과 버튼(설정 카드 의 op) — 영역 이름으로 그 영역에 붙어, 그 화면의 컨트롤러와 역할
 * 판정을 그대로 탄다. 버튼의 카드는 설정 카드 의 인자로 세워 누르면 같은 길로 돌아온다.
 *
 * <p>영역({@link com.daquv.quvi.agent.tool.settings.SettingArea})과 나뉜 까닭: 기록과 버튼은 대화의 상태(카드를 그릴 화면,
 * 카드가 실을 인자)와 factory 만 꺼내는 컨트롤러가 필요하고, 영역은 설정 값의 plan·apply 만 안다. 붙는 영역이 없거나 꺼졌으면 서지
 * 않는다 — 화면이 라우트째 없는 것과 같다.
 */
public interface SettingAreaPart {

    /** 붙는 영역의 이름 — {@code SettingArea#name()}. */
    String area();

    default List<SettingAction> views() {
        return List.of();
    }

    default List<SettingAction> buttons() {
        return List.of();
    }

    /**
     * 이 part 의 view 를 영역의 읽는 사람 밖에도 여는 역할 — 그 기록이 다른 화면(Resources Version)의 것이라 그 화면을 여는 사람도
     * 읽는다. 이 역할만 가진 사람에게 영역은 목록에 서되 view 만 읽힌다. 빈 집합이면 영역의 읽는 사람만.
     */
    default Set<QuviRole> viewReaders() {
        return Set.of();
    }

    /**
     * 영역의 읽기 역할은 부르는 쪽이 이미 쟀다. filters 의 칸 이름도 그 view 의 {@link SettingAction#takes} 안인 것을 부르는 쪽이 쟀다.
     *
     * @param offset 설정 읽기 의 offset — 잘린 본문을 이어 읽는 자리. 없으면 null
     * @return 도구 응답 — 거절도 응답이다
     */
    default String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                        Integer offset) {
        throw new IllegalStateException(area() + " has no views");
    }

    /**
     * 영역의 쓰기 역할과 values·id 의 칸 이름은 부르는 쪽이 이미 쟀다. 카드는 {@code args} 를 그대로(또는 카드가 정한 값을 더해)
     * 싣는다.
     *
     * @return 도구 응답 — 거절도, 카드도, 누른 결과도 응답이다
     */
    default String press(ToolState state, String toolName, EditSettingAreasArgs args, Long universeId) {
        throw new IllegalStateException(area() + " has no buttons");
    }
}
