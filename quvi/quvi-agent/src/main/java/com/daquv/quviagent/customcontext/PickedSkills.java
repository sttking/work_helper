package com.daquv.quviagent.customcontext;

import java.util.List;

/**
 * 마켓에서 고른 skill — 고른 사람의 턴에만, 그 사람의 별칭으로 실린다. 턴의 조립이 마켓을 이것으로만 본다.
 */
public interface PickedSkills {

    /** 그 사람이 고른 skill 을 지금 실리는 revision 으로 — 이름은 별칭이다. 내려간 skill 의 것은 없다. */
    List<TurnCustomContext.Item> carried(String userId);

    /** 그 턴에 실려 본문을 읽어 온 마켓 항목을 사용으로 센다 — skill·턴마다 한 번. 턴 도중 구독을 거뒀어도 센다. */
    void used(String userId, String workflowId, List<Long> itemIds);
}
