package com.daquv.quviagent.customcontext;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

/**
 * 사람 소유 memory·skill — quvi-data 의 custom context 표의 그 사람 USER 줄을 읽고 쓴다. 이 줄을 쓰는 서버는 quring 하나다. 보고 고치는 것은
 * 그 사람의 줄 전부이고({@link #held}), 턴에 싣는 것은 그 가운데 Orchestrator 에 실리는 줄이다({@link #loaded}). 권한은 부르는 쪽이 본다.
 *
 * <p>계약: 트랜잭션은 부르는 쪽이 연다.
 */
@Slf4j
@Service
class PersonContexts {

    /** 한 줄과 본문·읽은 자리. */
    record Held(PersonCustomContext row, String body, CustomContextPlacement.Scope scope) {
    }

    private final PersonCustomContextRepository items;
    private final QuviTexts texts;

    PersonContexts(PersonCustomContextRepository items, QuviTexts texts) {
        this.items = items;
        this.texts = texts;
    }

    /** 그 사람의 줄 가운데 quring 의 Orchestrator 에 실리는 것 — 켜짐과 무관하게, quvi-data 가 싣는 순서(priority, id)다. */
    List<Held> loaded(String owner) {
        return held(owner).stream().filter(h -> h.scope().reachesOrchestrator()).toList();
    }

    /** 그 사람의 줄 전부 — 본문·자리까지. */
    List<Held> held(String owner) {
        List<PersonCustomContext> rows = items.findOwned(owner);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, PersonPlacements.Stored> placed = PersonPlacements.of(rows, texts);
        Map<String, String> bodies = texts.readMany(QuviTexts.CUSTOM_CONTEXT,
                rows.stream().map(r -> String.valueOf(r.getId())).toList(), QuviTexts.BODY);
        return rows.stream().map(r -> new Held(r, bodies.get(String.valueOf(r.getId())),
                placed.get(r.getId()).read())).toList();
    }

    /** 경로가 지목한 사람의 줄 — 다른 사람의 줄은 없는 것과 같다. */
    Held require(String owner, Long id) {
        return held(owner).stream().filter(h -> h.row().getId().equals(id)).findFirst()
                .orElseThrow(CustomContextRejected::notFound);
    }

    /**
     * 새 줄 — 켜진 채 태어나고 Orchestrator 에 실린다. memory 면 같은 node 의 켜진 memory 를 끈다.
     *
     * @return 만든 줄과 꺼진 memory 의 줄
     */
    Created create(String actor, String owner, CustomContextKind kind, String title, String description, String body,
                   LocalDateTime at) {
        String name = CustomContextRules.normalizeName(title);
        CustomContextRules.requireRegistrable(Ownership.PERSON, kind, name, description, body);
        requireFreeName(owner, name, null);
        PersonCustomContext row = items.saveAndFlush(PersonCustomContext.builder().ownerKey(owner).kind(kind)
                .title(name).description(description).priority(0).on(true).createdBy(actor)
                .agentTypes(CustomContextPlacement.NEW_ITEM_AGENT_TYPES).nodes(CustomContextPlacement.NEW_ITEM_NODES)
                .at(at).build());
        texts.write(QuviTexts.CUSTOM_CONTEXT, String.valueOf(row.getId()), QuviTexts.BODY, body);
        Held created = new Held(row, body, CustomContextPlacement.read(row.getAgentTypes(), row.getNodes()));
        return new Created(created, turnOffOverlapping(owner, created, at));
    }

    record Created(Held item, List<PersonCustomContext> turnedOff) {
    }

    /** @param name null 이면 이름을 그대로 둔다 */
    Held edit(String owner, Long id, String name, String description, String body, LocalDateTime at) {
        Held held = require(owner, id);
        PersonCustomContext row = held.row();
        CustomContextRules.requireBody(Ownership.PERSON, body);
        CustomContextRules.requireCondition(row.getKind(), description);
        String newName = row.getTitle();
        if (name != null) {
            String normalized = CustomContextRules.normalizeName(name);
            if (!normalized.equals(row.getTitle())) {
                CustomContextRules.requireName(normalized);
                requireFreeName(owner, normalized, id);
                CustomContextRules.requireNotProductSkillName(row.getKind(), normalized);
                newName = normalized;
            }
        }
        texts.write(QuviTexts.CUSTOM_CONTEXT, String.valueOf(id), QuviTexts.BODY, body);
        row.edit(newName, description, row.getPriority(), at);
        items.saveAndFlush(row);
        return new Held(row, body, held.scope());
    }

    /** @return 이 켜기로 꺼진 다른 memory 의 줄 */
    List<PersonCustomContext> turn(String owner, Long id, boolean on, LocalDateTime at) {
        Held held = require(owner, id);
        held.row().turn(on, at);
        items.saveAndFlush(held.row());
        return on ? turnOffOverlapping(owner, held, at) : List.of();
    }

    /**
     * 실릴 자리를 새 줄과 같은 Orchestrator 하나로 바꾼다 — 다른 자리에만 실리던 줄은 어디에도 실리지 않으므로 덧붙이지 않고 갈아 끼운다.
     *
     * @return 이 옮기기로 꺼진 다른 memory 의 줄
     */
    List<PersonCustomContext> loadHere(String owner, Long id, LocalDateTime at) {
        Held held = require(owner, id);
        PersonCustomContext row = held.row();
        items.place(id, CustomContextPlacement.NEW_ITEM_AGENT_TYPES, CustomContextPlacement.NEW_ITEM_NODES);
        // 이 트랜잭션의 다음 읽기는 이 사본이다 — 메모리 위의 자리도 맞춘다.
        row.place(CustomContextPlacement.NEW_ITEM_AGENT_TYPES, CustomContextPlacement.NEW_ITEM_NODES);
        row.touch(at);
        items.saveAndFlush(row);
        return turnOffOverlapping(owner, new Held(row, held.body(),
                CustomContextPlacement.read(row.getAgentTypes(), row.getNodes())), at);
    }

    PersonCustomContext delete(String owner, Long id) {
        PersonCustomContext row = require(owner, id).row();
        remove(row);
        return row;
    }

    /** 그 사람의 줄과 본문을 모두 — Orchestrator 에 실리지 않는 줄까지. @return 지운 줄 수 */
    int purge(String owner) {
        List<PersonCustomContext> rows = items.findOwnedOfAnyKind(owner);
        rows.forEach(this::remove);
        return rows.size();
    }

    boolean nameTaken(String owner, String name, Long excludeId) {
        String wanted = CustomContextRules.nameKey(name);
        return items.findOwned(owner).stream()
                .filter(r -> excludeId == null || !excludeId.equals(r.getId()))
                .anyMatch(r -> wanted.equals(CustomContextRules.nameKey(r.getTitle())));
    }

    private void requireFreeName(String owner, String name, Long excludeId) {
        if (nameTaken(owner, name, excludeId)) {
            throw CustomContextRejected.invalid("customContext.nameTaken", "the name is already used: " + name
                    + " (a person's memories and skills share one set of names, off ones included)");
        }
    }

    private void remove(PersonCustomContext row) {
        // 본문을 먼저 지운다 — 줄이 먼저 사라지면 본문을 찾을 키를 잃는다. 옛 자리 칸도 같은 키에 있어 함께 지워진다.
        texts.deleteEntity(QuviTexts.CUSTOM_CONTEXT, String.valueOf(row.getId()));
        items.delete(row);
        items.flush();
    }

    /**
     * memory 는 node 마다 하나 켜진다 — {@code chosen} 이 켜진 memory 면, 같은 사람의 켜진 memory 가운데 한 node 에 함께 실리는 것을
     * 끈다(Orchestrator 에 실리지 않는 memory 는 겹치지 않으므로 건드리지 않는다). 켤 때만 부른다.
     */
    private List<PersonCustomContext> turnOffOverlapping(String owner, Held chosen, LocalDateTime at) {
        if (chosen.row().getKind() != CustomContextKind.MEMORY || !chosen.row().isOn()) {
            return List.of();
        }
        List<PersonCustomContext> off = new ArrayList<>();
        for (Held other : held(owner)) {
            PersonCustomContext r = other.row();
            if (!r.getId().equals(chosen.row().getId()) && r.getKind() == CustomContextKind.MEMORY && r.isOn()
                    && other.scope().overlaps(chosen.scope())) {
                r.turn(false, at);
                items.saveAndFlush(r);
                off.add(r);
            }
        }
        return off;
    }
}
