package com.daquv.quviagent.store;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.relay.OpenableAddresses;

/**
 * 대화의 기록에서 사람이 친 말만 가린다(PCF-I14, PCF-I20) — 사람이 연 턴의 첫말만이다: 턴에 보탠 말은 앱이나 다른 대화가 보낸 것과 가려지지
 * 않는다.
 */
@Component
public class PersonsWords {

    // 이보다 짧은 선택지("네")는 사람의 말 어디에나 들어 있다 — 말 전체가 그것일 때만 카드의 답으로 본다.
    private static final int TELLING = 4;

    private final QuringWorkflowRepository workflows;
    private final QuringNodeRepository nodes;
    private final QuringTexts texts;

    PersonsWords(QuringWorkflowRepository workflows, QuringNodeRepository nodes, QuringTextStoreRepository texts) {
        this.workflows = workflows;
        this.nodes = nodes;
        this.texts = new QuringTexts(texts);
    }

    /** 이 대화에 사람들이 친 말 — 카드에서 고른 선택지의 글도 사람의 말로 남아 섞여 있다. */
    List<String> in(String sessionId) {
        return of(workflows.findBySessionId(sessionId));
    }

    /** 이 대화의 마지막 턴을 {@code person} 이 자기 말로 열었으면 그 말. 트리거·앱·다른 대화가 열었거나, 에이전트가 쓴 선택지를 고른 것이면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<String> ofLastTurn(String sessionId, String person) {
        return workflows.findFirstBySessionIdAndWorkflowTypeOrderByWorkflowSeqDesc(sessionId, DbSessionStore.TYPE_AGENT)
                .filter(w -> person.equals(w.getUserId()))
                .flatMap(w -> of(List.of(w)).stream().filter(said -> !said.isBlank()).findFirst())
                .filter(said -> !picked(sessionId, said));
    }

    private List<String> of(List<QuringWorkflow> turns) {
        List<String> own = turns.stream()
                .filter(w -> DbSessionStore.TYPE_AGENT.equals(w.getWorkflowType()) && w.getTriggerId() == null
                        && w.getStartedBy() == null && w.getRetractedAt() == null)
                .map(QuringWorkflow::getWorkflowId).toList();
        return texts.readFields(QuringTexts.WORKFLOW, own).values().stream().flatMap(said -> said.values().stream())
                .map(body -> MessageJson.read(body, MessageJson.SaidBody.class))
                .filter(said -> MessageJson.SaidBody.USER.equals(said.role()) && !Boolean.TRUE.equals(said.joined())
                        && said.text() != null && !OpenableAddresses.isAppNotice(said.text()))
                .map(MessageJson.SaidBody::text).toList();
    }

    private boolean picked(String sessionId, String said) {
        List<String> ids = nodes.findOfSession(sessionId, List.of("question")).stream().map(QuringNode::getNodeId).toList();
        return texts.readMany(QuringTexts.NODE, ids, QuringTexts.BODY).values().stream()
                .map(body -> MessageJson.read(body, Entry.Question.class))
                .flatMap(q -> Stream.concat(q.options().stream(), q.questions().stream().map(UserQuestion::options)
                        .flatMap(List::stream).map(UserQuestion.Option::label)))
                .filter(Objects::nonNull).map(String::strip).filter(option -> !option.isEmpty())
                .anyMatch(option -> said.strip().equals(option) || option.length() >= TELLING && said.contains(option));
    }
}
