package com.daquv.quviagent.relay;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.IntSupplier;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.store.ConfirmationTexts;
import lombok.extern.slf4j.Slf4j;

/**
 * 확인 대기를 DB 에 두는 {@link ConfirmationBroker}. 기다리는 스레드는 확인을 낸 프로세스에 있고 결정은 어느 프로세스에서든 온다 —
 * 결정은 {@code waiting} 줄의 조건부 갱신 한 문장이고, 기다리는 쪽은 그 줄의 상태를 주기로 읽는다(같은 프로세스의 결정은 바로
 * 깨운다).
 *
 * <p>트랩: 만료와 "아직 대기인가"의 판정은 DB 시각과 DB 의 조건부 갱신이 한다. 읽은 상태로 결정하지 않는다 — 읽은 뒤 다른
 * 프로세스가 바꿀 수 있다. 처리 시계는 화면에 보일 만료 시각과 DB 에 닿지 못할 때의 안전망에만 쓴다.
 */
@Slf4j
final class DbConfirmationBroker implements ConfirmationBroker {

    private static final String WAITING = "waiting";
    private static final String APPROVED = "approved";
    private static final String REJECTED = "rejected";
    private static final String EXPIRED = "expired";
    private static final String CANCELLED = "cancelled";
    private static final String DONE = "done";
    // DB 에 닿지 못해 상태를 못 읽을 때 만료를 이만큼 더 기다린 뒤 포기한다.
    private static final long GIVE_UP_AFTER_EXPIRY_MS = 5_000;

    private final QuringConfirmationRepository repository;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final RelaySettings settings;
    private final AuditLog audit;
    private final ConfirmationTexts texts;
    private final IssuedHandoff handoff = new IssuedHandoff();
    private final Map<String, CompletableFuture<Void>> waiters = new ConcurrentHashMap<>();
    // 비밀 칸은 기다리는 스레드가 있는 이 프로세스의 메모리에만 둔다 — DB 의 줄에는 값도 이름도 없다.
    private final Map<String, Set<String>> requiredSecrets = new ConcurrentHashMap<>();
    private final Map<String, CardSecrets> heldSecrets = new ConcurrentHashMap<>();
    // form 칸의 값도 같다 — 틀은 카드를 낸 이 프로세스가 들고, 받은 값은 기다리는 스레드로만 건너간다.
    private final Map<String, Map<String, Object>> forms = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> heldContent = new ConcurrentHashMap<>();
    private final Map<String, CardEdits> edits = new ConcurrentHashMap<>();
    private final Map<String, List<ConfirmCard.Change>> heldChanges = new ConcurrentHashMap<>();

    DbConfirmationBroker(QuringConfirmationRepository repository, PlatformTransactionManager transactionManager,
                         Clock clock, RelaySettings settings, AuditLog audit, ConfirmationTexts texts) {
        this.texts = texts;
        this.repository = repository;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.settings = settings;
        this.audit = audit;
    }

    @Override
    public Ended await(GateWorkflow workflow, String sessionId, String owner, String tool, ConfirmCard card,
                       List<String> modelNote, AuditEntry.Basis because) {
        String id = Confirmations.idPrefix(card) + UUID.randomUUID();
        long ttlMs = settings.confirmationTtl().toMillis();
        long expiresAt = clock.millis() + ttlMs;
        int summaryBytes = card.textBytes();
        CompletableFuture<Void> changed = new CompletableFuture<>();
        waiters.put(id, changed);
        requiredSecrets.put(id, new LinkedHashSet<>(card.secretFields()));
        if (!card.form().isEmpty()) {
            forms.put(id, card.form());
        }
        if (!card.issues().isEmpty()) {
            handoff.expect(id);
        }
        if (card.edits() != null) {
            edits.put(id, card.edits());
        }
        try {
            tx.executeWithoutResult(s -> repository.insert(id, sessionId, workflow.workflowId(), owner, tool,
                    summaryBytes, Math.max(1, settings.confirmationTtl().toSeconds())));
            Entry.Confirmation entry = Confirmations.entry(id, tool, card, expiresAt, WAITING, modelNote);
            audit.record(line(sessionId, workflow.workflowId(), tool, id, AuditEntry.Action.CONFIRMATION_REQUESTED, owner, null)
                    .because(because));
            workflow.emit(new OrchestratorEvent.EntryStarted(workflow.workflowId(), entry));

            String end = waitForEnd(workflow, sessionId, tool, id, owner, changed, expiresAt + GIVE_UP_AFTER_EXPIRY_MS);
            String shown = switch (end) {
                case APPROVED -> "approved";
                case REJECTED -> "rejected";
                case CANCELLED -> "cancelled";
                default -> "expired";
            };
            String edited = APPROVED.equals(end) || DONE.equals(end) ? tx.execute(s -> texts.take(id)) : null;
            if (edited != null) {
                entry = entry.withMessage(entry.message().withText(edited));
            }
            List<ConfirmCard.Change> changes = APPROVED.equals(end) ? heldChanges.remove(id) : null;
            if (changes != null) {
                entry = entry.withChanges(Confirmations.changes(changes));
            }
            workflow.emit(new OrchestratorEvent.EntryCompleted(workflow.workflowId(), entry.withState(shown)));
            Outcome outcome = switch (end) {
                case APPROVED, DONE -> Outcome.APPROVED;
                case REJECTED -> Outcome.REJECTED;
                case EXPIRED -> Outcome.EXPIRED;
                default -> Outcome.CANCELLED;
            };
            if (outcome != Outcome.APPROVED) {
                handoff.forget(id);
            }
            CardSecrets secrets = heldSecrets.remove(id);
            Map<String, Object> content = heldContent.remove(id);
            boolean approved = outcome == Outcome.APPROVED;
            return new Ended(outcome, id, expiresAt, approved && secrets != null ? secrets : CardSecrets.NONE,
                    approved && content != null ? content : Map.of(), edited, changes);
        } finally {
            waiters.remove(id);
            requiredSecrets.remove(id);
            heldSecrets.remove(id);
            forms.remove(id);
            heldContent.remove(id);
            edits.remove(id);
            heldChanges.remove(id);
        }
    }

    @Override
    public void issued(String confirmationId, Map<String, String> values) {
        handoff.deliver(confirmationId, values);
    }

    @Override
    public void done(GateWorkflow workflow, String tool, String confirmationId, ConfirmCard card, List<String> modelNote,
                     long expiresAt) {
        try {
            tx.executeWithoutResult(s -> repository.done(confirmationId));
        } catch (RuntimeException e) {
            log.warn("confirmation {} could not be marked done: {}", confirmationId, e.toString());
        }
        workflow.emit(new OrchestratorEvent.EntryCompleted(workflow.workflowId(),
                Confirmations.entry(confirmationId, tool, card, expiresAt, DONE, modelNote)));
    }

    @Override
    public DecisionResult decide(String confirmationId, Decision decision, String decider, CardSecrets secrets,
                                 Map<String, Object> content, String text) {
        Optional<QuringConfirmation> found = confirmationId == null ? Optional.empty()
                : tx.execute(s -> repository.findById(confirmationId));
        if (found.isEmpty()) {
            return DecisionResult.NOT_FOUND;
        }
        QuringConfirmation row = found.get();
        if (row.getOwnerId() == null || decider == null || !row.getOwnerId().equals(decider)) {
            auditRow(row, AuditEntry.Action.CONFIRMATION_DENIED, decider, "NOT_OWNER");
            return DecisionResult.NOT_OWNER;
        }
        String target = decision == Decision.APPROVE ? APPROVED : REJECTED;
        boolean approving = decision == Decision.APPROVE;
        boolean filling = content != null && !content.isEmpty() || ConfirmForm.asks(confirmationId)
                || CardEdits.asks(confirmationId);
        if (approving && (secrets != null && !secrets.isEmpty() || filling || IssuedHandoff.issuing(confirmationId))) {
            // 값을 받을 스레드가 다른 프로세스에 있다 — 값을 DB 에 두지 않으려고 결정을 받지 않고 카드를 그대로 둔다.
            if (!waiters.containsKey(confirmationId)) {
                auditRow(row, AuditEntry.Action.CONFIRMATION_DENIED, decider, "SECRETS_ELSEWHERE");
                return DecisionResult.ELSEWHERE;
            }
        }
        if (approving && !Confirmations.textFits(confirmationId, text)) {
            auditRow(row, AuditEntry.Action.CONFIRMATION_DENIED, decider, "FORM_INVALID");
            return DecisionResult.FORM_INVALID;
        }
        Set<String> required = requiredSecrets.get(confirmationId);
        if (approving && required != null && !Confirmations.filled(required, secrets)) {
            auditRow(row, AuditEntry.Action.CONFIRMATION_DENIED, decider, "SECRETS_MISSING");
            return DecisionResult.SECRETS_MISSING;
        }
        Map<String, Object> form = forms.get(confirmationId);
        Map<String, Object> answered = approving && form != null ? ConfirmForm.answer(form, content) : null;
        if (approving && form != null && answered == null) {
            auditRow(row, AuditEntry.Action.CONFIRMATION_DENIED, decider, "FORM_INVALID");
            return DecisionResult.FORM_INVALID;
        }
        CardEdits editable = edits.get(confirmationId);
        if (approving && editable != null) {
            Map<String, Object> given = content == null ? Map.of() : content;
            try {
                List<ConfirmCard.Change> changes = editable.check(given);
                if (!given.isEmpty()) {
                    answered = Map.copyOf(given);
                    heldChanges.put(confirmationId, changes);
                }
            } catch (CardEdits.Refused e) {
                auditRow(row, AuditEntry.Action.CONFIRMATION_DENIED, decider, "FORM_INVALID");
                return DecisionResult.refused(e);
            }
        }
        if (approving && secrets != null && !secrets.isEmpty()) {
            heldSecrets.put(confirmationId, secrets);
        }
        if (answered != null) {
            heldContent.put(confirmationId, answered);
        }
        Integer decided = tx.execute(s -> {
            int moved = repository.decide(confirmationId, target, decider);
            if (moved == 1 && approving && text != null) {
                texts.put(confirmationId, text);
            }
            return moved;
        });
        if (decided == null || decided != 1) {
            heldSecrets.remove(confirmationId);
            heldContent.remove(confirmationId);
            heldChanges.remove(confirmationId);
        }
        if (decided != null && decided == 1) {
            auditRow(row, decision == Decision.APPROVE ? AuditEntry.Action.CONFIRMATION_APPROVED
                    : AuditEntry.Action.CONFIRMATION_REJECTED, decider,
                    editable != null && answered != null ? Confirmations.EDITED : null);
            CompletableFuture<Void> local = waiters.get(confirmationId);
            if (local != null) {
                local.complete(null);
            }
            if (approving && handoff.expects(confirmationId)) {
                return DecisionResult.acceptedWith(handoff.take(confirmationId));
            }
            return DecisionResult.ACCEPTED;
        }
        // 진 쪽이다 — 왜 졌는지를 가른다. 대기였는데 만료했거나 턴이 더는 돌지 않으면 그 끝을 기록해 둔다.
        tx.executeWithoutResult(s -> repository.expire(confirmationId));
        String now = tx.execute(s -> repository.statusOf(confirmationId)).orElse(null);
        if (WAITING.equals(now)) {
            tx.executeWithoutResult(s -> repository.cancelOrphaned());
            now = tx.execute(s -> repository.statusOf(confirmationId)).orElse(null);
        }
        boolean lapsed = now == null || EXPIRED.equals(now) || CANCELLED.equals(now);
        auditRow(row, AuditEntry.Action.CONFIRMATION_DENIED, decider, lapsed ? "EXPIRED" : "USED");
        return lapsed ? DecisionResult.EXPIRED : DecisionResult.USED;
    }

    @Override
    public Optional<CardEdits> edits(String confirmationId, String person) {
        CardEdits held = confirmationId == null ? null : edits.get(confirmationId);
        if (held == null || person == null) {
            return Optional.empty();
        }
        return tx.execute(s -> repository.findById(confirmationId)).filter(row -> person.equals(row.getOwnerId()))
                .map(row -> held);
    }

    // ===== 내부 =====

    private String waitForEnd(GateWorkflow workflow, String sessionId, String tool, String id, String owner,
                              CompletableFuture<Void> changed, long giveUpAtMillis) {
        long pollMs = settings.confirmationPoll().toMillis();
        while (true) {
            String status = readStatus(id);
            if (status == null && clock.millis() >= giveUpAtMillis) {
                return EXPIRED;
            }
            if (status != null && !WAITING.equals(status)) {
                return status;
            }
            if (status != null && transition(() -> repository.expire(id))) {
                audit(sessionId, workflow.workflowId(), tool, id, AuditEntry.Action.CONFIRMATION_EXPIRED, owner, null);
                continue;
            }
            if (workflow.isCancelled() && transition(() -> repository.cancel(id))) {
                audit(sessionId, workflow.workflowId(), tool, id, AuditEntry.Action.CONFIRMATION_CANCELLED, owner, null);
                continue;
            }
            try {
                changed.get(pollMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                // 다시 DB 의 상태를 읽는다
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                if (transition(() -> repository.cancel(id))) {
                    audit(sessionId, workflow.workflowId(), tool, id, AuditEntry.Action.CONFIRMATION_CANCELLED, owner,
                            null);
                }
                return CANCELLED;
            } catch (ExecutionException e) {
                // changed 는 예외로 끝나지 않는다
            }
        }
    }

    /** 상태. 줄이 없으면(정리가 지웠다) 취소로 본다. DB 에 닿지 못하면 null 이고 호출자가 안전망으로 끝낸다. */
    private String readStatus(String id) {
        try {
            return tx.execute(s -> repository.statusOf(id)).orElse(CANCELLED);
        } catch (RuntimeException e) {
            log.warn("confirmation {} status could not be read: {}", id, e.toString());
            return null;
        }
    }

    private boolean transition(IntSupplier statement) {
        try {
            Integer moved = tx.execute(s -> statement.getAsInt());
            return moved != null && moved == 1;
        } catch (RuntimeException e) {
            log.warn("confirmation transition failed: {}", e.toString());
            return false;
        }
    }

    private void auditRow(QuringConfirmation row, AuditEntry.Action action, String actor, String code) {
        audit(row.getSessionId(), row.getWorkflowId(), row.getTool(), row.getConfirmationId(), action, actor, code);
    }

    private void audit(String sessionId, String workflowId, String tool, String id, AuditEntry.Action action,
                       String actor, String code) {
        audit.record(line(sessionId, workflowId, tool, id, action, actor, code));
    }

    private AuditEntry line(String sessionId, String workflowId, String tool, String id, AuditEntry.Action action,
                            String actor, String code) {
        return new AuditEntry(Instant.now(clock), sessionId, workflowId, actor, action, tool, id, code, null, null);
    }
}
