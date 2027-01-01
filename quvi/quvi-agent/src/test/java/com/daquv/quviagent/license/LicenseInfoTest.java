package com.daquv.quviagent.license;

import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.info.Info;

import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — quring-agent 의 {@code /info} 는 License 의 상태와 배포처 이름·기한·설명·id 를 싣는다. 설명이 없으면 그 칸이
 *          빠지고, License 가 없으면 상태만 있다.
 *
 * Rule: DEP-C4
 */
class LicenseInfoTest {

    private final DeploymentLicense license = mock(DeploymentLicense.class);

    @Test
    void theStatusAndTheFourFields() {
        when(license.status()).thenReturn("expired");
        when(license.license()).thenReturn(Optional.of(new License("id-1", "Acme HQ production",
                LocalDate.of(2027, 12, 31), "2026-12-17T03:00:00+00:00", "renewal")));

        assertThat(contributed()).isEqualTo(Map.of("license", Map.of("status", "expired", "id", "id-1",
                "deployment", "Acme HQ production", "expires", "2027-12-31", "note", "renewal")));
    }

    @Test
    void onlyTheStatusWithoutALicense() {
        when(license.status()).thenReturn("missing");
        when(license.license()).thenReturn(Optional.empty());

        assertThat(contributed()).isEqualTo(Map.of("license", Map.of("status", "missing")));
    }

    private Map<String, Object> contributed() {
        Info.Builder builder = new Info.Builder();
        new LicenseInfo(license).contribute(builder);
        return builder.build().getDetails();
    }
}
