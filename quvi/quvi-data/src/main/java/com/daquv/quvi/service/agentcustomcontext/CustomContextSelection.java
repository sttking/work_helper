package com.daquv.quvi.service.agentcustomcontext;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;

import java.util.ArrayList;
import java.util.List;

/**
 * 한 agent session 이 version 의 켜짐 위에 얹는 선택 — memory 하나, skill 여럿(이름). session 속성이라
 * version 행의 status 를 바꾸지 않고, 다른 session·다른 사람에게 가지 않는다.
 *
 * <p>계약: 선택이 있으면 그 session 에는 여기 이름이 오른 것만 실린다 — version 에서 꺼진 것을 켤 수도,
 * 켜진 것을 끌 수도 있다. 선택이 없으면({@code null}) version 의 status 그대로다. 빈 선택은 "이 session 에는
 * 아무것도 싣지 않는다" 이지 "선택 없음" 이 아니다.
 */
public record CustomContextSelection(String memory, List<String> skills) {

    public CustomContextSelection {
        memory = memory == null || memory.isBlank() ? null : memory.strip();
        List<String> cleaned = new ArrayList<>();
        if (skills != null) {
            for (String s : skills) {
                if (s != null && !s.isBlank() && !cleaned.contains(s.strip())) cleaned.add(s.strip());
            }
        }
        skills = List.copyOf(cleaned);
    }

    public boolean includes(AgentCustomContext item) {
        if (item == null || item.getTitle() == null) return false;
        if (item.getKind() == AgentCustomContextKind.MEMORY) {
            return memory != null && memory.equals(item.getTitle());
        }
        return skills.contains(item.getTitle());
    }
}
