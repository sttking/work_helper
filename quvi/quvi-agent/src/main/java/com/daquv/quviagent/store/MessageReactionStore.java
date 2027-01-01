package com.daquv.quviagent.store;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 메시지 방(MSG-I12)과 에이전트 대화의 이모지 공감 반응 저장소.
 */
@Component
public class MessageReactionStore {

    public enum Status {
        OK, NOT_FOUND, RECALLED, BAD_EMOJI
    }

    public record RoomReactResult(Status status, List<MessageReactions.ReactionItem> reactions) {
    }

    public record SessionReactResult(Status status, String workflowId, boolean added,
                                     List<MessageReactions.ReactionItem> reactions) {
    }

    private final QuringMessageReactionRepository reactions;
    private final QuringEventRepository events;
    private final QuringWorkflowRepository workflows;
    private final DbSessionStore store;
    private final TransactionTemplate tx;
    private final Clock clock = Clock.systemUTC();

    MessageReactionStore(QuringMessageReactionRepository reactions, QuringEventRepository events,
                         QuringWorkflowRepository workflows, DbSessionStore store,
                         PlatformTransactionManager transactionManager) {
        this.reactions = reactions;
        this.events = events;
        this.workflows = workflows;
        this.store = store;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * 메시지 방의 말 하나에 이모지 반응을 달거나 뗀다(MSG-I12). 그 말이 보이는지와 누가 한 말인지는 부르는 쪽이 먼저 가린다 — 턴의
     * {@code userId} 는 에이전트의 답에서도 부른 사람이라 여기서는 가릴 수 없다.
     *
     * @param add true 면 달기, false 면 떼기, null 이면 토글
     */
    public RoomReactResult reactInRoom(String roomId, String person, String messageId, String emoji, Boolean add) {
        if (!MessageReactions.isAllowed(emoji)) {
            return new RoomReactResult(Status.BAD_EMOJI, List.of());
        }
        RoomReactResult result = tx.execute(status -> {
            Optional<QuringWorkflow> found = events.findOf(roomId, List.of(messageId)).stream().findFirst()
                    .flatMap(e -> workflows.findById(e.getWorkflowId()));
            if (found.isEmpty()) {
                return new RoomReactResult(Status.NOT_FOUND, List.of());
            }
            QuringWorkflow w = found.get();
            if (!roomId.equals(w.getSessionId()) || DbSessionStore.TYPE_NOTICE.equals(w.getWorkflowType())) {
                return new RoomReactResult(Status.NOT_FOUND, List.of());
            }
            if (w.getRecalledAt() != null) {
                return new RoomReactResult(Status.RECALLED, List.of());
            }
            apply(roomId, w.getWorkflowId(), messageId, person, emoji, add);
            List<MessageReactions.ReactionItem> current = MessageReactions.group(
                    reactions.findByEntries(roomId, List.of(messageId)), person);
            return new RoomReactResult(Status.OK, current);
        });
        if (result != null && result.status() == Status.OK) {
            // MSG-I12: 반응은 방 화면에만 알리고 푸시·토스트·안 읽음 수에는 영향이 없다.
            store.notifyRoomChanged(roomId);
        }
        return result;
    }

    /**
     * 에이전트 대화의 말 하나에 이모지 반응을 달거나 뗀다.
     *
     * @param add true 면 달기, false 면 떼기, null 이면 토글
     */
    public SessionReactResult reactInSession(String sessionId, String person, String entryId, String emoji,
                                             Boolean add) {
        if (!MessageReactions.isAllowed(emoji)) {
            return new SessionReactResult(Status.BAD_EMOJI, null, false, List.of());
        }
        return tx.execute(status -> {
            Optional<QuringEvent> ev = events.findOf(sessionId, List.of(entryId)).stream().findFirst();
            if (ev.isEmpty()) {
                return new SessionReactResult(Status.NOT_FOUND, null, false, List.of());
            }
            String workflowId = ev.get().getWorkflowId();
            boolean added = apply(sessionId, workflowId, entryId, person, emoji, add);
            List<MessageReactions.ReactionItem> current = MessageReactions.group(
                    reactions.findByEntries(sessionId, List.of(entryId)), person);
            return new SessionReactResult(Status.OK, workflowId, added, current);
        });
    }

    public Map<String, List<MessageReactions.ReactionItem>> reactionsFor(String sessionId,
                                                                         Collection<String> entryIds, String viewer) {
        if (entryIds == null || entryIds.isEmpty()) {
            return Map.of();
        }
        return tx.execute(status -> MessageReactions.groupByEntry(
                reactions.findByEntries(sessionId, entryIds), viewer));
    }

    public void deleteOf(String sessionId, String entryId) {
        tx.executeWithoutResult(status -> reactions.deleteByEntry(sessionId, entryId));
    }

    private boolean apply(String sessionId, String workflowId, String entryId, String person, String emoji,
                          Boolean add) {
        Optional<QuringMessageReaction> existing = reactions.findOne(sessionId, entryId, person, emoji);
        boolean wantAdd = add != null ? add : existing.isEmpty();
        if (wantAdd) {
            if (existing.isEmpty()) {
                reactions.save(new QuringMessageReaction(
                        UUID.randomUUID().toString(), sessionId, workflowId, entryId, person, emoji,
                        LocalDateTime.now(clock)));
            }
            return true;
        }
        existing.ifPresent(r -> reactions.deleteById(r.getReactionId()));
        return false;
    }
}
