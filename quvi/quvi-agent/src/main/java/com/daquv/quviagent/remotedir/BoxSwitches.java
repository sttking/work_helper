package com.daquv.quviagent.remotedir;

import org.springframework.stereotype.Component;

/**
 * 사내 박스의 두 스위치(RD-I30) — 박스마다 하나, 사람마다 하나. 줄이 없으면 켜져 있다: 스위치는 멈추는 길이지 허락이 아니다. 기억해 두지 않고 물을
 * 때마다 읽는다.
 */
@Component
public class BoxSwitches {

    private final QuringBoxSwitchRepository rows;
    private final QuringPersonBoxSwitchRepository people;

    BoxSwitches(QuringBoxSwitchRepository rows, QuringPersonBoxSwitchRepository people) {
        this.rows = rows;
        this.people = people;
    }

    public boolean isOn(String box) {
        return rows.findById(box).map(QuringBoxSwitch::isEnabled).orElse(true);
    }

    /** 이 사람이 사내 박스를 쓰는가 — 끄면 그 사람의 에이전트가 모든 박스에서 멈춘다. */
    public boolean isOnFor(String person) {
        return people.findById(person).map(QuringPersonBoxSwitch::isEnabled).orElse(true);
    }
}
