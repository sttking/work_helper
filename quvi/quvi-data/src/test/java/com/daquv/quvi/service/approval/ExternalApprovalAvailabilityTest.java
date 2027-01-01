package com.daquv.quvi.service.approval;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.config.ConfigSurface;
import com.daquv.quvi.repository.UniverseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 바깥 승인 방식은 배포가 주소를 설정했을 때만 있다: 주소가 비어 있거나 없으면 아무것도 보내지 않는 문이 서고, 주소가
 * 있으면 바깥으로 보내는 문이 선다 — 둘이 함께 서지도 둘 다 빠지지도 않는다. 주소·비밀·상태 주소는 설정 표면에서 비밀로 선언돼 기동 로그에
 * 값이 찍히지 않는다.
 *
 * <p>같은 일을 {@code @ConditionalOnProperty(havingValue="")} 로 하면 빈 문자열(compose 가 비워 넘기는 값)도 "있음" 으로 읽혀 주소 없는
 * 배포에서도 문이 두 개 서거나 주소 있는 배포에서도 빈 문이 선다 — 그 모양을 잠근다.
 *
 * Rule: AP-I3
 */
class ExternalApprovalAvailabilityTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            // EgressHttpClient 는 이 빈 뒤에 서도록 @DependsOn 이 걸려 있다 — 이 시험은 TLS 정책을 시험하지 않는다.
            .withBean("egressTlsConfig", Object.class, Object::new)
            .withBean(EgressHttpClient.class, () -> mock(EgressHttpClient.class))
            .withBean(UniverseRepository.class, () -> mock(UniverseRepository.class))
            .withUserConfiguration(DisabledExternalApprovalGateway.class, ExternalApprovalClient.class);

    @Test
    void withoutAnAddressOnlyTheClosedDoorStands() {
        for (String blank : List.of("quvi.approval.external.url=", "quvi.approval.external.url=   ", "unrelated=1")) {
            runner.withPropertyValues(blank).run(context -> {
                assertThat(context).hasSingleBean(ExternalApprovalGateway.class);
                assertThat(context.getBean(ExternalApprovalGateway.class)).isInstanceOf(DisabledExternalApprovalGateway.class);
                assertThat(context.getBean(ExternalApprovalGateway.class).available()).isFalse();
            });
        }
    }

    @Test
    void withAnAddressOnlyTheSendingDoorStands() {
        runner.withPropertyValues("quvi.approval.external.url=http://10.0.0.5/approve",
                "quvi.approval.external.secret=whsec_" + "A".repeat(43) + "=").run(context -> {
            assertThat(context).hasSingleBean(ExternalApprovalGateway.class);
            assertThat(context.getBean(ExternalApprovalGateway.class)).isInstanceOf(ExternalApprovalClient.class);
            assertThat(context.getBean(ExternalApprovalGateway.class).available()).isTrue();
        });
    }

    @Test
    void theAddressTheSecretAndTheStatusAddressAreSecretKeysOfTheConfigSurface() {
        for (String name : List.of("quvi.approval.external.url", "quvi.approval.external.secret",
                "quvi.approval.external.status-url")) {
            assertThat(ConfigSurface.all()).filteredOn(k -> k.name().equals(name)).singleElement()
                    .satisfies(k -> assertThat(k.secret()).as(name).isTrue());
        }
    }
}
