package com.daquv.quvi.service.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;

/**
 * Purpose: invariant — 메일 통로의 허용 도메인 목록은 Universe 설정 배포 행의 한 칸(UTF-8 byte) 안에서만 저장된다. 줄 수 상한 안이어도
 * 칸을 넘는 목록은 저장 전에 "너무 깁니다" 로 거절되고 아무것도 쓰이지 않으며, 칸에 드는 목록은 그대로 읽힌다.
 *
 * Rule: DL-I20
 */
class AllowedMailDomainsFitTheirColumnTest {

    // DNS 이름 한 마디의 상한.
    private static final int LONGEST_LABEL = 63;

    @Test
    void aListOverTheColumnIsRefusedBeforeTheWrite() throws Exception {
        Map<Long, UniverseConfig> rows = new HashMap<>();
        NotificationMailSettings mail = new NotificationMailSettings(UniverseConfigRows.inMemory(rows), null,
                false, "", 25, "", "", false, "");
        List<String> domains = new ArrayList<>();
        while (!Utf8Text.exceedsBytes(JsonMappers.DATE_AS_STRING.writeValueAsString(domains),
                NotificationMailSettings.MAX_DOMAINS_JSON_BYTES)) {
            domains.add(longDomain(domains.size()));
        }
        assertThat(domains).hasSizeLessThanOrEqualTo(NotificationMailDomains.MAX_DOMAINS);

        assertThatThrownBy(() -> mail.saveDomains(domains)).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT);
            assertThat(e.getMessage()).contains("너무 깁니다").doesNotContain("byte");
        });
        assertThat(rows).isEmpty();

        List<String> fitting = domains.subList(0, domains.size() - 1);
        mail.saveDomains(fitting);
        assertThat(mail.current().allowedDomains()).isEqualTo(fitting);
    }

    private static String longDomain(int i) {
        String label = ("d" + i + "-").concat("a".repeat(LONGEST_LABEL)).substring(0, LONGEST_LABEL);
        return label + "." + label + "." + label + ".example.com";
    }
}
