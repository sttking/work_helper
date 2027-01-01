package com.daquv.quvi.service.instance;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.InstanceMessage;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.InstanceMessageRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.extern.slf4j.Slf4j;

/**
 * 한 process 앞으로 신호를 보내는 우편함 — {@code quvi_instance_message}. 받는 쪽은 자기 앞(instance id + boot id) 우편만 읽고,
 * 꺼낼 때 지운다. 같은 우편을 두 곳이 함께 꺼내도 지운 쪽 하나만 처리한다(at-most-once).
 *
 * <p>본문은 받은 그대로의 문자열이다. 칸(4000 byte)보다 길면 text_store 에 두고 행에는 그 사실만 적는다 — 둘은 한 트랜잭션에
 * 들어가므로 받는 쪽이 본문 없는 행을 보지 않는다.
 */
@Slf4j
@Service
public class InstanceMessages implements InstanceRegistry.Departure {

    /** 받는 process. */
    public record Target(String instanceId, String bootId) {
    }

    public record Message(String messageId, String kind, String payload, boolean payloadInTextStore) {
    }

    private final InstanceMessageRepository repository;
    private final TextStoreService textStore;
    private final InstanceIdProvider instance;
    private final TransactionTemplate transaction;
    private final AtomicInteger sendSeq = new AtomicInteger();

    public InstanceMessages(InstanceMessageRepository repository, TextStoreService textStore,
                            InstanceIdProvider instance, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.textStore = textStore;
        this.instance = instance;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public void send(Target to, String kind, String payload, long nowMillis) {
        // 고정 길이라 message_id 사전순 = (보낸 쪽 밀리초, 보낸 쪽 순번) 순 — 같은 process 가 보낸 것끼리는 보낸 순서다. 다른 process 가
        // 보낸 것끼리는 시계가 달라 밀리초로도 도착순이 아니다. 끝의 난수는 같은 밀리초·순번의 충돌만 막는다. 27자라 text_store 의
        // field_name(30자)에도 든다.
        String messageId = String.format("%013d-%04x-%08x", nowMillis, sendSeq.getAndIncrement() & 0xFFFF,
                ThreadLocalRandom.current().nextInt());
        boolean external = payload != null
                && payload.getBytes(StandardCharsets.UTF_8).length > InstanceMessage.PAYLOAD_MAX_BYTES;
        transaction.executeWithoutResult(s -> {
            if (external) {
                textStore.write(TextStoreEntityType.INSTANCE_MESSAGE, to.bootId(), messageId, payload);
            }
            repository.insert(messageId, to.instanceId(), to.bootId(), kind, external ? null : payload, external);
        });
    }

    /** 이 process 앞 우편 중 {@code kinds} 의 것을 보낸 순으로 — 지우지 않는다. */
    public List<Message> peek(Collection<String> kinds) {
        List<InstanceMessage> rows = transaction.execute(s ->
                repository.findByInstanceIdAndBootIdOrderByMessageIdAsc(instance.get(), instance.bootId()));
        List<Message> out = new ArrayList<>();
        if (rows == null) return out;
        for (InstanceMessage row : rows) {
            if (!kinds.contains(row.getKind())) continue;
            boolean external = Boolean.TRUE.equals(row.getPayloadInTextStore());
            String payload = external
                    ? textStore.read(TextStoreEntityType.INSTANCE_MESSAGE, instance.bootId(), row.getMessageId())
                    : row.getPayload();
            out.add(new Message(row.getMessageId(), row.getKind(), payload, external));
        }
        return out;
    }

    /** 꺼낸다 — true 를 받은 쪽만 그 우편을 처리한다. */
    public boolean claim(Message message) {
        return Boolean.TRUE.equals(transaction.execute(s -> {
            if (repository.deleteOne(message.messageId()) != 1) {
                return false;
            }
            if (message.payloadInTextStore()) {
                textStore.deleteByField(TextStoreEntityType.INSTANCE_MESSAGE, instance.bootId(), message.messageId());
            }
            return true;
        }));
    }

    @Override
    public void departed(String instanceId, String bootId) {
        transaction.executeWithoutResult(s -> {
            repository.deleteAddressedTo(instanceId, bootId);
            textStore.deleteByEntity(TextStoreEntityType.INSTANCE_MESSAGE, bootId);
        });
    }

    @Override
    public void sweepUnregistered() {
        // 긴 본문은 받는 process 의 boot id 로 묶여 있다 — 우편 행과 같이 등록된 boot 가 아닌 것을 한 문장씩 범위로 지운다.
        transaction.executeWithoutResult(s -> {
            repository.deleteUnaddressed();
            repository.deleteUnregisteredBodies(TextStoreEntityType.INSTANCE_MESSAGE.code());
        });
    }
}
