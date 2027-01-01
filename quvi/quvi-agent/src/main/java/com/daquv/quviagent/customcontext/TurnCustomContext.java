package com.daquv.quviagent.customcontext;

import java.util.List;

/**
 * 한 턴에 실릴 수 있는 조직·Group·개인 memory·skill 과 마켓에서 고른 skill — 켜진 것만, 본문까지. Product skill 의 가림은 조립하는
 * 쪽이 한다.
 *
 * <p>계약: Group 항목은 그 턴에 적용되는 Group 의 것뿐이고 Group 이름 순이다. 개인 항목과 마켓 skill 은 그 턴을 연 계정의 것뿐이고, 개인
 * 컨텍스트 설정이 꺼져 있으면 비어 있다. 마켓 skill 의 이름은 그 사람의 별칭이다.
 */
public record TurnCustomContext(List<Item> organizationMemories, List<Item> groupMemories, List<Item> personMemories,
                                List<Item> organizationSkills, List<Item> groupSkills, List<Item> personSkills,
                                List<Item> marketSkills) {

    public static final TurnCustomContext NONE = new TurnCustomContext(List.of(), List.of(), List.of(), List.of());

    /**
     * @param description  skill 의 적용 조건 — memory 면 null
     * @param marketItemId 마켓에서 고른 skill 이면 그 마켓 항목의 id, 아니면 null
     */
    public record Item(String name, String description, String body, Long marketItemId) {

        public Item(String name, String description, String body) {
            this(name, description, body, null);
        }
    }

    public TurnCustomContext(List<Item> organizationMemories, List<Item> personMemories,
                             List<Item> organizationSkills, List<Item> personSkills) {
        this(organizationMemories, List.of(), personMemories, organizationSkills, List.of(), personSkills);
    }

    public TurnCustomContext(List<Item> organizationMemories, List<Item> groupMemories, List<Item> personMemories,
                             List<Item> organizationSkills, List<Item> groupSkills, List<Item> personSkills) {
        this(organizationMemories, groupMemories, personMemories, organizationSkills, groupSkills, personSkills,
                List.of());
    }

    public TurnCustomContext {
        organizationMemories = List.copyOf(organizationMemories);
        groupMemories = List.copyOf(groupMemories);
        personMemories = List.copyOf(personMemories);
        organizationSkills = List.copyOf(organizationSkills);
        groupSkills = List.copyOf(groupSkills);
        personSkills = List.copyOf(personSkills);
        marketSkills = List.copyOf(marketSkills);
    }

    /** 턴 시작에 읽는다 — 읽지 못하면 던지고, 부르는 쪽은 custom context 없이 턴을 간다. */
    @FunctionalInterface
    public interface Source {

        Source NONE = (initiator, universe) -> TurnCustomContext.NONE;

        /**
         * @param initiator 턴을 연 계정 — null 이면 개인 항목이 없다
         * @param universe  대화가 선 Universe — 이 Universe 에 닿는 Group 과 어느 Universe 에도 닿지 않는 Group 의 항목이 실린다(null 이면 뒤의 것만)
         */
        TurnCustomContext forTurn(String initiator, Long universe);

        /**
         * 마켓에서 고른 skill 의 사용을 센다 — 한 턴에 여러 번 불러도 skill 마다 한 번이다. {@code marketItemIds} 는 그 턴에 실렸고 본문을 읽어
         * 온 것의 {@link Item#marketItemId}(실패한 호출은 없다) — 이름으로 넘기면 같은 이름의 앞선 skill 을 부른 것과 갈리지 않는다.
         * 실패해도 던지지 않는다: 사용을 못 센 것이 턴을 실패로 만들지 않는다.
         */
        default void used(String initiator, String workflowId, List<Long> marketItemIds) {
        }
    }
}
