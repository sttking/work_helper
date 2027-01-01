package com.daquv.quviagent.coordination;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

/**
 * 한 DB 를 함께 쓰는 두 인스턴스 가운데 이 프로세스가 새 턴을 여는 쪽인가. 자리는 DB 의 한 줄이 쥐므로 둘이 함께 쥘 수 없고, 다시 떠도
 * 그대로다. 자리를 옮기는 것은 {@link #activate} 뿐이다 — 쥔 쪽이 죽어도 다른 쪽이 저절로 쥐지 않는다.
 *
 * <p>계약: 인스턴스 주소를 정하지 않은 배포는 인스턴스가 하나다 — 늘 새 턴을 열고 DB 에 묻지 않는다.
 */
@Slf4j
public final class InstanceRole {

    private static final String SLOT = "agent";
    private static final int ADDRESS_MAX = 255;

    private final QuringActiveInstanceRepository active;
    private final QuringInstanceRepository instances;
    private final AgentInstance self;
    private final TransactionTemplate own;
    private final URI address;
    private final long staleSeconds;

    /** @param address 다른 인스턴스가 이 프로세스의 API 를 직접 부르는 주소. 비면 인스턴스가 하나다 */
    InstanceRole(QuringActiveInstanceRepository active, QuringInstanceRepository instances, AgentInstance self,
                 PlatformTransactionManager transactionManager, String address, long staleMs) {
        this.active = active;
        this.instances = instances;
        this.self = self;
        this.own = new TransactionTemplate(transactionManager);
        // 부르는 쪽의 트랜잭션 안에서 INSERT 가 충돌하면 PostgreSQL 은 그 트랜잭션 전체를 무른다.
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.address = parsed(address);
        this.staleSeconds = Math.max(1, staleMs / 1000);
        if (this.address != null && !self.explicit()) {
            throw new IllegalStateException("QUVI_AGENT_INSTANCE_ADDRESS needs QUVI_INSTANCE_ID: the instance that opens "
                    + "new turns is remembered by its name");
        }
    }

    private static URI parsed(String address) {
        if (address == null || address.isBlank()) {
            return null;
        }
        String text = address.strip().replaceAll("/+$", "");
        URI uri;
        try {
            uri = URI.create(text);
        } catch (IllegalArgumentException e) {
            uri = null;
        }
        if (uri == null || uri.getHost() == null || uri.getPort() < 0 || !uri.getPath().isEmpty()
                || !"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme()) || text.length() > ADDRESS_MAX) {
            throw new IllegalStateException("QUVI_AGENT_INSTANCE_ADDRESS must be http(s)://<host>:<port>, at most "
                    + ADDRESS_MAX + " characters");
        }
        return uri;
    }

    /** 이 배포가 두 인스턴스로 도는가. */
    public boolean shared() {
        return address != null;
    }

    /** 이 프로세스가 새 턴을 여는가. 부를 때마다 DB 를 읽는다 — 자리가 옮겨진 뒤에 옛 쪽이 하나라도 더 열지 않게. */
    public boolean opensTurns() {
        return address == null || holder().filter(self.instanceId()::equals).isPresent();
    }

    /** 자리를 쥔 인스턴스의 이름. 아무도 쥔 적이 없으면 빈 값. */
    public Optional<String> holder() {
        return address == null ? Optional.of(self.instanceId()) : own.execute(s -> active.holder(SLOT));
    }

    /** 자리를 이 인스턴스로 옮긴다. 이미 쥐고 있어도 된다. */
    public void activate() {
        if (address == null) {
            return;
        }
        Integer handed = own.execute(s -> active.hand(SLOT, self.instanceId()));
        if (handed == null || handed == 0) {
            if (!insert()) {
                own.executeWithoutResult(s -> active.hand(SLOT, self.instanceId()));
            }
        }
        log.info("[instance] {} now opens the new turns", self.instanceId());
    }

    /** 아무도 쥔 적이 없는 DB 에서 먼저 뜬 쪽이 쥔다. */
    void claimIfNever() {
        if (address != null && holder().isEmpty() && insert()) {
            log.info("[instance] {} opens the new turns: no instance held the place", self.instanceId());
        }
    }

    private boolean insert() {
        try {
            own.executeWithoutResult(s -> active.insert(SLOT, self.instanceId()));
            return true;
        } catch (DataIntegrityViolationException raced) {
            return false;
        }
    }

    /** 이 프로세스의 주소를 자기 생존 기록에 적는다 — 다른 인스턴스가 여기로 요청을 넘긴다. */
    String address() {
        return address == null ? null : address.toString();
    }

    /** 살아 있는 그 프로세스의 주소. 죽었거나 주소를 적지 않았으면 빈 값. */
    public Optional<URI> addressOf(String instanceId, String bootId) {
        return address == null ? Optional.empty()
                : own.execute(s -> instances.liveAddress(instanceId, bootId, staleSeconds)).map(URI::create);
    }

    /** 살아 있는 다른 인스턴스의 주소 — 인스턴스가 하나면 비어 있다. */
    public List<URI> otherAddresses() {
        return address == null ? List.of() : own.execute(s -> instances.liveAddressesOfOthers(self.instanceId(), staleSeconds)).stream()
                .distinct().map(URI::create).toList();
    }

    /** 자리를 쥔 인스턴스의 살아 있는 프로세스의 주소 — 이 프로세스가 쥐었으면 빈 값. */
    public Optional<URI> addressOfHolder() {
        return address == null ? Optional.empty() : holder().filter(name -> !name.equals(self.instanceId()))
                .flatMap(name -> own.execute(s -> instances.liveAddresses(name, staleSeconds)).stream().findFirst())
                .map(URI::create);
    }
}
