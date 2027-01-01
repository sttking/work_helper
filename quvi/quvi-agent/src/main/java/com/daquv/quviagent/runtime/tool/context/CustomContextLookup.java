package com.daquv.quviagent.runtime.tool.context;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.customcontext.CustomContextKind;
import com.daquv.quviagent.customcontext.CustomContextRejected;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits;
import com.daquv.quviagent.customcontext.OrchestratorContextEdits.Visible;
import com.daquv.quviagent.customcontext.Ownership;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.words.Words;

/**
 * memory·skill 도구가 나누는 것 — 인자 읽기, 항목의 모양, 이름으로 찾기. 찾을 곳은 늘 그 턴을 연 사람에게 보이는 목록이다.
 *
 * <p>kind 도 가른다: 이름만 맞는 다른 kind 를 집으면 {@code type=memory} 로 부른 삭제가 skill 을 지운다. 그때는 찾지 못했다고 하지 않고
 * 실제 kind 를 알려 거부한다. 조직·Group·그 사람 가운데 둘이 같은 이름을 가지면 고르지 않고 거부한다 — 하나를 골라 주면 agent 는 무엇을
 * 고쳤는지 모른 채 성공 응답을 받는다.
 */
final class CustomContextLookup {

    static final String TYPE_MEMORY = "memory";
    static final String TYPE_SKILL = "skill";
    static final String VALID_TYPES_MESSAGE = "'type' must be one of: memory, skill";
    static final String ORGANIZATION = "organization";
    static final String GROUP = "group";
    static final String PERSON = "person";
    static final String NO_PERSON = "No person is present in this turn, so nothing is asked for or written.";

    private CustomContextLookup() {
    }

    /** @param error null 이면 찾은 것이고, 아니면 그대로 돌려줄 도구 응답이다 */
    record Result(Visible item, String error) {
    }

    /** @return 받는 값이 아니면 null */
    static String type(Map<String, Object> args) {
        String type = text(args, "type");
        return TYPE_MEMORY.equals(type) || TYPE_SKILL.equals(type) ? type : null;
    }

    /** 문자열이 아니거나 비었으면 null — 앞뒤 공백은 남긴다(본문). */
    static String text(Map<String, Object> args, String key) {
        return args.get(key) instanceof String s && !s.isBlank() ? s : null;
    }

    static boolean kindMatches(String type, Visible item) {
        return switch (type) {
            case TYPE_MEMORY -> item.kind() == CustomContextKind.MEMORY;
            case TYPE_SKILL -> item.kind() == CustomContextKind.SKILL;
            // 다른 type 이 여기로 잘못 오면 모든 kind 를 내지 말고 바로 드러나게 한다.
            default -> throw new IllegalStateException("Not a custom context type: " + type);
        };
    }

    static String typeOf(Visible item) {
        return item.kind() == CustomContextKind.SKILL ? TYPE_SKILL : TYPE_MEMORY;
    }

    static String ownerOf(Visible item) {
        return switch (item.ownership()) {
            case ORGANIZATION -> ORGANIZATION;
            case GROUP -> GROUP;
            case PERSON -> PERSON;
            case UNREAD -> throw new IllegalStateException("an item of an unknown owner is not shown");
        };
    }

    /**
     * 목록의 한 항목 — 본문은 싣지 않는다(GetContext 의 몫). 목록이 켜진 것뿐이라 켜짐 여부도 싣지 않는다: 모두 같은 값인 칸을 실으면
     * agent 는 그것이 갈릴 수 있는 축이라고 읽는다. GetContext 도 이 모양 위에 본문을 얹는다 — 칸은 여기서만 고친다.
     */
    static Map<String, Object> toItem(Visible item) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", item.name());
        out.put("owner", ownerOf(item));
        if (item.ownership() == Ownership.GROUP) {
            out.put("group", item.groupName());
        }
        out.put("kind", item.kind().name());
        if (item.kind() == CustomContextKind.SKILL) {
            out.put("when", item.description());
        }
        return out;
    }

    /** @param group Group 의 이름 — Group 항목만 거른다. null 이면 어느 Group 이든 */
    static Result find(List<Visible> all, String type, String name, String owner, String group) {
        String title = name.strip();
        if (owner != null && !ORGANIZATION.equals(owner) && !GROUP.equals(owner) && !PERSON.equals(owner)) {
            return new Result(null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "'owner' must be one of: organization, group, person"));
        }
        List<Visible> named = all.stream().filter(v -> title.equals(v.name()))
                .filter(v -> owner == null || owner.equals(ownerOf(v)))
                .filter(v -> group == null || v.ownership() != Ownership.GROUP || group.strip().equals(v.groupName()))
                .toList();
        List<Visible> ofType = named.stream().filter(v -> kindMatches(type, v)).toList();
        if (ofType.isEmpty()) {
            if (!named.isEmpty()) {
                String actual = typeOf(named.get(0));
                return new Result(null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "'" + title + "' is a " + actual + ", not a " + type + ". Call again with type=" + actual + "."));
            }
            return new Result(null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No " + type + " named '" + title
                    + "'" + (owner == null ? "" : " owned by the " + owner) + " is on for this person. ListContexts"
                    + " lists the ones there are; one that is off is not listed."));
        }
        if (ofType.size() > 1) {
            List<String> owners = ofType.stream().map(v -> v.ownership() == Ownership.GROUP
                    ? "group '" + v.groupName() + "'" : ownerOf(v)).distinct().toList();
            return new Result(null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "More than one owner has a " + type + " named '" + title + "': " + String.join(", ", owners)
                            + ". Specify 'owner', and 'group' for a Group's item."));
        }
        return new Result(ofType.get(0), null);
    }

    /**
     * 개인 항목을 고치거나 지운 결과의 끝 — agent 가 사람에게 되돌릴 자리를 말할 수 있게 한다(quvi-data 의 {@code PERSONAL_COMMIT_NOTE}).
     *
     * @param taken 비어 있으면 상태가 마지막 commit 과 같아 찍지 않았다 — 그 commit 이 바로 전의 상태다
     */
    static String personalCommitNote(Optional<CustomContextApi.Commit> taken) {
        return " — it was the person's own, which loads into their turns at once; "
                + taken.map(c -> "a commit of their own Memory and Skills was taken just before (commit " + c.id() + ")")
                        .orElse("their latest commit already holds the state just before")
                + ", so they can restore it on their screen";
    }

    /** 저장소가 받지 않은 쓰기 — 아무것도 남지 않았다. */
    static String refused(CustomContextRejected e, String name) {
        if ("customContext.notFound".equals(e.code())) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'" + name + "' is no longer there — it was"
                    + " deleted or turned off after it was listed. Nothing was written.");
        }
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Refused: " + e.getMessage()
                + ". Nothing was written.");
    }

    /** 조직·Group 항목의 신청이 거절됐다 — 권한 없음은 다시 불러도 풀리지 않으니 따로 말한다. */
    static String requestRefused(CustomContextRejected e, String name) {
        if ("auth.forbidden".equals(e.code())) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "The person in this turn may not change the"
                    + " organization's or a Group's Memory and Skills (that needs the permission to write them), so no"
                    + " Approval Request was made and nothing changed. Tell them; someone who holds that permission can"
                    + " ask for it.");
        }
        return refused(e, name);
    }

    /** 신청이 바꾸는 것의 주인 — 응답의 말에 쓴다. */
    static String ownerPhrase(String groupName) {
        return groupName == null ? "the organization" : "the Group '" + groupName + "'";
    }

    /**
     * 조직·Group 항목의 신청 앞에 확인 카드를 세우는가 — 자기 변경을 바로 적용하는 사람이거나, 대화 밖의 문이다: 거기서는 기다리는 신청도 첫
     * 호출로 내지 않는다(AGH-I41). 신청할 수 없는 사람에게는 묻지 않는다 — 신청이 그대로 거절된다.
     */
    static boolean asksBeforeRequest(OrchestratorContextEdits edits, String person, ToolGate gate, boolean applies) {
        return applies || gate.sessionId() == null && edits.mayRequestShared(person);
    }

    /**
     * 확인 카드의 앞 줄들 — 누르면 되는 일 한 문장과, 누구에게 언제 닿는지.
     *
     * @param op      add·change·delete
     * @param applies 조직·Group 항목에서 누르면 바로 적용되는가 — 아니면 신청만 낸다. 그 사람의 항목이면 읽지 않는다
     */
    static List<String> cardSummary(String op, String type, String name, Ownership ownership, String groupName,
                                    boolean applies) {
        String item = CardValue.code("kind", TYPE_SKILL.equals(type) ? "SKILL" : "MEMORY").said() + " \"" + name + "\"";
        String lead = "card.lead.context." + op;
        if (ownership == Ownership.PERSON) {
            String effect = "card.effect.context.own." + op;
            return List.of(Words.say(lead, "target", Words.say("card.target.ownItem", "item", item)),
                    Words.say(effect));
        }
        String target = groupName == null ? Words.say("card.target.organizationItem", "item", item)
                : Words.say("card.target.groupItem", "item", item, "group", groupName);
        if (!applies) {
            String ask = "card.lead.context.ask." + op;
            return List.of(Words.say(ask, "target", target), Words.say("card.effect.context.ask"));
        }
        return List.of(Words.say(lead, "target", target),
                Words.say(groupName == null ? "card.effect.context.organization" : "card.effect.context.group"));
    }

    /** {@code description} 은 여기서 설명이 아니라 skill 의 적용 조건이다. */
    static ConfirmCard.Change condition(String from, String to) {
        return AreaSupport.changeNamed("description", Words.say("card.item.context.description"), from, to);
    }

    /**
     * Approval Request 의 결과 — 기다리는지 곧바로 적용됐는지를 말한다. 기다리는 변경은 어느 턴에도 실리지 않는다.
     *
     * @param verb      create·change·delete
     * @param groupName null 이면 조직 항목이다
     */
    static Map<String, Object> requested(CustomContextApi.Change change, String verb, String type, String name,
                                         String groupName) {
        boolean applied = "APPROVED".equals(change.state());
        String what = ownerPhrase(groupName) + " " + type + " '" + name + "'";
        String message = applied
                ? "Approval Request " + change.id() + " to " + verb + " " + what + " was approved by the person on the"
                        + " confirmation card. It takes effect from the next turn."
                : "Approval Request " + change.id() + " asks to " + verb + " " + what + ". It is " + change.state()
                        + ": nothing changes and no turn loads it until someone who may approve it does. Tell the"
                        + " person it is waiting for approval.";
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("id", change.id());
        request.put("state", change.state());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", message);
        data.put("approvalRequest", request);
        data.put("name", change.name());
        return data;
    }
}
