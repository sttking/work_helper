package com.daquv.quviagent.relay;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.adapter.event.Entry;

/**
 * 한 프로세스의 메모리에 두는 {@link ConfirmationBroker} — 시험과 DB 없는 실행(관계 저장소 {@code memory})용이다. 확인을 낸
 * 프로세스에서만 결정을 받는다. 만료 시각은 주입한 시계가 정한다.
 */
final class InMemoryConfirmationBroker implements ConfirmationBroker {

    private enum State { WAITING, APPROVED, REJECTED, EXPIRED, CANCELLED }

    private static final class Pending {
        final String id;
        final String sessionId;
        final String workflowId;
        final String owner;
        final String tool;
        final Set<String> secretFields;
        final long expiresAtMillis;
        final Map<String, Object> form;
        final CardEdits edits;
        volatile List<ConfirmCard.Change> changes;
        volatile CardSecrets secrets = CardSecrets.NONE;
        volatile Map<String, Object> content = Map.of();
        volatile String text;
        final AtomicReference<State> state = new AtomicReference<>(State.WAITING);
        final CompletableFuture<Void> changed = new CompletableFuture<>();

        Pending(String id, String sessionId, String workflowId, String owner, String tool, Set<String> secretFields,
                long expiresAtMillis, ConfirmCard card) {
            this.id = id;
            this.sessionId = sessionId;
            this.workflowId = workflowId;
            this.owner = owner;
            this.tool = tool;
            this.secretFields = secretFields;
            this.expiresAtMillis = expiresAtMillis;
            this.form = card.form();
            this.edits = card.edits();
        }
    }

    private final Clock clock;
    private final RelaySettings settings;
    private final AuditLog audit;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final IssuedHandoff handoff = new IssuedHandoff();

    InMemoryConfirmationBroker(Clock clock, RelaySettings settings, AuditLog audit) {
        this.clock = clock;
        this.settings = settings;
        this.audit = audit;
    }

    @Override
    public Ended await(GateWorkflow workflow, String sessionId, String owner, String tool, ConfirmCard card,
                       List<String> modelNote, AuditEntry.Basis because) {
        purge();
        long expiresAt = clock.millis() + settings.confirmationTtl().toMillis();
        String id = Confirmations.idPrefix(card) + UUID.randomUUID();
        Pending p = new Pending(id, sessionId, workflow.workflowId(), owner, tool,
                new LinkedHashSet<>(card.secretFields()), expiresAt, card);
        pending.put(p.id, p);
        if (!card.issues().isEmpty()) {
            handoff.expect(p.id);
        }
        Entry.Confirmation entry = Confirmations.entry(p.id, tool, card, expiresAt, "waiting", modelNote);
        audit.record(line(p, AuditEntry.Action.CONFIRMATION_REQUESTED, owner, null).because(because));
        workflow.emit(new OrchestratorEvent.EntryStarted(workflow.workflowId(), entry));

        State end = waitForEnd(workflow, p);
        String shown = switch (end) {
            case APPROVED -> "approved";
            case REJECTED -> "rejected";
            case CANCELLED -> "cancelled";
            default -> "expired";
        };
        String edited = end == State.APPROVED ? p.text : null;
        if (edited != null) {
            entry = entry.withMessage(entry.message().withText(edited));
        }
        List<ConfirmCard.Change> changes = end == State.APPROVED ? p.changes : null;
        if (changes != null) {
            entry = entry.withChanges(Confirmations.changes(changes));
        }
        workflow.emit(new OrchestratorEvent.EntryCompleted(workflow.workflowId(), entry.withState(shown)));
        Outcome outcome = switch (end) {
            case APPROVED -> Outcome.APPROVED;
            case REJECTED -> Outcome.REJECTED;
            case EXPIRED -> Outcome.EXPIRED;
            default -> Outcome.CANCELLED;
        };
        if (outcome != Outcome.APPROVED) {
            handoff.forget(p.id);
        }
        CardSecrets secrets = outcome == Outcome.APPROVED ? p.secrets : CardSecrets.NONE;
        Map<String, Object> content = outcome == Outcome.APPROVED ? p.content : Map.of();
        p.secrets = CardSecrets.NONE;
        p.content = Map.of();
        p.text = null;
        return new Ended(outcome, p.id, expiresAt, secrets, content, edited, changes);
    }

    @Override
    public void issued(String confirmationId, Map<String, String> values) {
        handoff.deliver(confirmationId, values);
    }

    @Override
    public void done(GateWorkflow workflow, String tool, String confirmationId, ConfirmCard card, List<String> modelNote,
                     long expiresAt) {
        workflow.emit(new OrchestratorEvent.EntryCompleted(workflow.workflowId(),
                Confirmations.entry(confirmationId, tool, card, expiresAt, "done", modelNote)));
    }

    @Override
    public DecisionResult decide(String confirmationId, Decision decision, String decider, CardSecrets secrets,
                                 Map<String, Object> content, String text) {
        Pending p = confirmationId == null ? null : pending.get(confirmationId);
        if (p == null) {
            return DecisionResult.NOT_FOUND;
        }
        if (p.owner == null || decider == null || !p.owner.equals(decider)) {
            audit(p, AuditEntry.Action.CONFIRMATION_DENIED, decider, "NOT_OWNER");
            return DecisionResult.NOT_OWNER;
        }
        if (clock.millis() >= p.expiresAtMillis) {
            expire(p);
            audit(p, AuditEntry.Action.CONFIRMATION_DENIED, decider, "EXPIRED");
            return DecisionResult.EXPIRED;
        }
        State target = decision == Decision.APPROVE ? State.APPROVED : State.REJECTED;
        if (decision == Decision.APPROVE && !Confirmations.filled(p.secretFields, secrets)) {
            audit(p, AuditEntry.Action.CONFIRMATION_DENIED, decider, "SECRETS_MISSING");
            return DecisionResult.SECRETS_MISSING;
        }
        if (decision == Decision.APPROVE && !Confirmations.textFits(p.id, text)) {
            audit(p, AuditEntry.Action.CONFIRMATION_DENIED, decider, "FORM_INVALID");
            return DecisionResult.FORM_INVALID;
        }
        Map<String, Object> answered = decision == Decision.APPROVE && !p.form.isEmpty()
                ? ConfirmForm.answer(p.form, content) : Map.of();
        if (answered == null) {
            audit(p, AuditEntry.Action.CONFIRMATION_DENIED, decider, "FORM_INVALID");
            return DecisionResult.FORM_INVALID;
        }
        List<ConfirmCard.Change> changes = null;
        if (decision == Decision.APPROVE && p.edits != null) {
            Map<String, Object> given = content == null ? Map.of() : content;
            try {
                List<ConfirmCard.Change> checked = p.edits.check(given);
                if (!given.isEmpty()) {
                    answered = Map.copyOf(given);
                    changes = checked;
                }
            } catch (CardEdits.Refused e) {
                audit(p, AuditEntry.Action.CONFIRMATION_DENIED, decider, "FORM_INVALID");
                return DecisionResult.refused(e);
            }
        }
        if (decision == Decision.APPROVE) {
            p.changes = changes;
            p.secrets = secrets;
            p.content = answered;
            p.text = text;
        }
        if (!p.state.compareAndSet(State.WAITING, target)) {
            p.secrets = CardSecrets.NONE;
            p.content = Map.of();
            p.text = null;
            boolean lapsed = p.state.get() == State.EXPIRED;
            audit(p, AuditEntry.Action.CONFIRMATION_DENIED, decider, lapsed ? "EXPIRED" : "USED");
            return lapsed ? DecisionResult.EXPIRED : DecisionResult.USED;
        }
        audit(p, decision == Decision.APPROVE ? AuditEntry.Action.CONFIRMATION_APPROVED
                : AuditEntry.Action.CONFIRMATION_REJECTED, decider, changes != null ? Confirmations.EDITED : null);
        p.changed.complete(null);
        if (decision == Decision.APPROVE && handoff.expects(p.id)) {
            return DecisionResult.acceptedWith(handoff.take(p.id));
        }
        handoff.forget(p.id);
        return DecisionResult.ACCEPTED;
    }

    @Override
    public Optional<CardEdits> edits(String confirmationId, String person) {
        Pending p = confirmationId == null ? null : pending.get(confirmationId);
        return p == null || p.edits == null || p.owner == null || !p.owner.equals(person) || p.state.get() != State.WAITING
                ? Optional.empty() : Optional.of(p.edits);
    }

    // ===== 내부 =====

    private State waitForEnd(GateWorkflow workflow, Pending p) {
        long pollMs = settings.confirmationPoll().toMillis();
        while (true) {
            State s = p.state.get();
            if (s != State.WAITING) {
                return s;
            }
            if (clock.millis() >= p.expiresAtMillis) {
                expire(p);
                continue;
            }
            if (workflow.isCancelled()) {
                if (p.state.compareAndSet(State.WAITING, State.CANCELLED)) {
                    audit(p, AuditEntry.Action.CONFIRMATION_CANCELLED, p.owner, null);
                }
                continue;
            }
            try {
                p.changed.get(pollMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // 다시 만료·취소를 살핀다
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                if (p.state.compareAndSet(State.WAITING, State.CANCELLED)) {
                    audit(p, AuditEntry.Action.CONFIRMATION_CANCELLED, p.owner, null);
                }
            } catch (ExecutionException e) {
                // changed 는 예외로 끝나지 않는다
            }
        }
    }

    private void expire(Pending p) {
        if (p.state.compareAndSet(State.WAITING, State.EXPIRED)) {
            audit(p, AuditEntry.Action.CONFIRMATION_EXPIRED, p.owner, null);
            p.changed.complete(null);
        }
    }

    // 끝난 확인은 재사용을 알아보도록 만료 뒤까지 남기고, 그 뒤 비운다.
    private void purge() {
        long now = clock.millis();
        pending.values().removeIf(p -> p.state.get() != State.WAITING && now >= p.expiresAtMillis);
    }

    private void audit(Pending p, AuditEntry.Action action, String actor, String code) {
        audit.record(line(p, action, actor, code));
    }

    private AuditEntry line(Pending p, AuditEntry.Action action, String actor, String code) {
        return new AuditEntry(Instant.now(clock), p.sessionId, p.workflowId, actor, action, p.tool, p.id, code, null, null);
    }
}
