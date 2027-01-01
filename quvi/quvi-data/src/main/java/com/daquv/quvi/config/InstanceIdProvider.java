package com.daquv.quvi.config;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * 이 JVM 인스턴스의 식별자. 다중 인스턴스(이중화) 배포에서 행의 소유 인스턴스(owner)로 기록된다.
 *
 * <p>{@link #get()} 은 owner label 일 뿐이다. 일치하는 owner 를 "내 이전 process 의 행" 으로 보고 정리해도 되는 것은
 * {@link #isExplicit()} 일 때뿐이며, 아니면 시간 기반 sweep 에 맡긴다.</p>
 */
@Slf4j
@Component
public class InstanceIdProvider {

    private final String instanceId;
    private final boolean explicit;
    private final String bootId = UUID.randomUUID().toString();

    public InstanceIdProvider(@Value("${quvi.instance-id:}") String configured) {
        this.explicit = configured != null && !configured.isBlank();
        this.instanceId = resolve(configured);
        log.info("instance-id resolved: {} ({}), boot-id: {}", instanceId, explicit ? "configured" : "fallback", bootId);
    }

    private static String resolve(String configured) {
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        try {
            String host = InetAddress.getLocalHost().getHostName();
            if (host != null && !host.isBlank()) {
                return host.trim();
            }
        } catch (UnknownHostException ignored) {
            // hostname 조회 불가 — UUID fallback
        }
        return "jvm-" + UUID.randomUUID();
    }

    /**
     * 운영자가 {@code quvi.instance-id} 로 정한 값인가. 아니면 HOSTNAME(compose 컨테이너는 재생성마다 바뀌고, 한 host 의
     * 여러 process 는 같은 값을 쓴다)이나 부팅마다 새 UUID 라, 이 값만으로 "내 이전 process 의 행" 을 가를 수 없다.
     */
    public boolean isExplicit() {
        return explicit;
    }

    /** 이 인스턴스의 식별자 (최대 255자, owner_instance 컬럼 폭 내). */
    public String get() {
        return instanceId;
    }

    /**
     * 이 JVM 기동 하나의 id(UUID 36자) — 소유자는 늘 {@link #get()} 과 이것의 쌍이다. instance id 는 설정에 따라 한 host 의 두
     * process 가 나눠 갖거나 재기동 뒤에도 같으므로, 그것만으로는 "살아 있는 그 process" 를 가리키지 못한다.
     */
    public String bootId() {
        return bootId;
    }
}
