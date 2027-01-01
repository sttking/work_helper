package com.daquv.quviagent.coordination;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 한 프로세스 앞 신호 — 받는 쪽이 {@link #take} 로 꺼낼 때 지운다. 받을 프로세스가 사라졌으면 스윕이 지운다.
 *
 * <p>계약: 살아 있는 프로세스가 하나뿐이면 아무도 꺼내러 오지 않는다 — 부르는 쪽이 {@link InstanceRegistry#liveCount()} 가 1 보다
 * 클 때만 {@link #take} 를 돌린다. payload 는 짧은 값이다(긴 글은 두지 않는다).
 */
public final class InstanceMessages implements Sweeper {

    public record Message(String id, String kind, String payload) {
    }

    private static final int MAX_PAYLOAD = 512;

    private final QuringInstanceMessageRepository repository;
    private final AgentInstance self;
    private final TransactionTemplate tx;
    private final long staleSeconds;

    public InstanceMessages(QuringInstanceMessageRepository repository, AgentInstance self,
                            PlatformTransactionManager transactionManager, long staleSeconds) {
        this.repository = repository;
        this.self = self;
        this.tx = new TransactionTemplate(transactionManager);
        this.staleSeconds = staleSeconds;
    }

    /** 한 프로세스(쌍)에게 신호를 보낸다. */
    public void send(String toInstanceId, String toBootId, String kind, String payload) {
        if (payload != null && payload.length() > MAX_PAYLOAD) {
            throw new IllegalArgumentException("payload 는 " + MAX_PAYLOAD + "자 이내여야 한다");
        }
        tx.executeWithoutResult(s -> repository.insert(UUID.randomUUID().toString(), toInstanceId, toBootId, kind,
                payload));
    }

    /** 이 프로세스 앞으로 온 신호를 오래된 것부터 꺼낸다 — 꺼낸 것은 지워진다. */
    public List<Message> take() {
        List<QuringInstanceMessage> pending = tx.execute(s -> repository.findFor(self.instanceId(), self.bootId()));
        List<Message> taken = new ArrayList<>();
        if (pending == null) {
            return taken;
        }
        for (QuringInstanceMessage message : pending) {
            Integer removed = tx.execute(s -> repository.deleteById(message.getMessageId()));
            if (removed != null && removed == 1) {
                taken.add(new Message(message.getMessageId(), message.getKind(), message.getPayload()));
            }
        }
        return taken;
    }

    @Override
    public String name() {
        return "instance-message";
    }

    @Override
    public int sweep() {
        Integer removed = tx.execute(s -> repository.deleteForDeparted(staleSeconds));
        return removed == null ? 0 : removed;
    }
}
