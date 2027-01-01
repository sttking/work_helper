package com.daquv.quviagent.settings;

import java.time.Instant;
import java.util.Map;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

import lombok.extern.slf4j.Slf4j;

/**
 * 옛 quvi 의 Universe 별 채팅 화면 자리 하한선 가운데 quring 에 화면이 있는 자리(SQL 편집기·SQL 단계·결과 내보내기·그림 첨부)를
 * 그 Universe 의 하한선으로 옮긴다(LLM-I27, CW-I13). 옛 값은 성긴 JSON 이라 정해진 자리만 옮기고 나머지는 기본값이 선다.
 *
 * <p>불변식: 그 Universe 의 그 자리에 줄이 이미 있으면 덮지 않는다. quring 에 화면이 없는 자리는 옮기지 않고 개수만 센다. 값·Universe id 는
 * 로그에 쓰지 않는다.
 */
@Slf4j
@Component
@Order(50)
class ChatFloorsImport implements EarlierSettingStep {

    static final String ACTOR = "first-start";

    private final QuviChatFloors old;
    private final ChatSurfaceFloors floors;
    private final AuditLog audit;

    ChatFloorsImport(QuviChatFloors old, ChatSurfaceFloors floors, AuditLog audit) {
        this.old = old;
        this.floors = floors;
        this.audit = audit;
    }

    @Override
    public String key() {
        return "chatFloors";
    }

    @Override
    public boolean run() {
        int carried = 0;
        int there = 0;
        int other = 0;
        for (QuviChatFloors.Universe universe : old.read()) {
            other += universe.otherSpots();
            for (Map.Entry<ChatSurface, ChatUiFloor> e : universe.floors().entrySet()) {
                if (floors.carry(ACTOR, universe.universeId(), e.getKey(), e.getValue())) {
                    carried++;
                } else {
                    there++;
                }
            }
        }
        log.info("[chat-floors-import] carried {} chat surface floor(s), {} already there; {} floor(s) for spots quring has"
                + " no screen for are not carried", carried, there, other);
        if (carried > 0) {
            audit.record(new AuditEntry(Instant.now(), null, null, ACTOR, AuditEntry.Action.SETTING_CHANGED,
                    "setting:chat-surfaces:first-start:" + carried, null, "FIRST_START", null, null));
        }
        return true;
    }
}
