package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.toolpolicy.McpGatewayService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — Tool Policy 기본값은 JSON boolean 으로 분명히 적었을 때만 바뀐다. 빠지거나 오타 난 필드, 문자열은
 * 거절되고, 기본 차단이 기본 허용으로 조용히 뒤집히지 않는다.
 */
class McpGatewayDefaultAllowFailsClosedTest {

    private final McpGatewayService gatewayService = mock(McpGatewayService.class);
    private final McpGatewayController controller = new McpGatewayController(gatewayService);

    @BeforeEach
    void signedInAsUniverseAdmin() {
        User me = User.builder().userId("admin").userPwd("").userNm("admin").build();
        UserFixtures.setAuthentication(me, Set.of(QuviRole.UNIVERSE_ADMIN));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void missingFieldMisspelledFieldAndNonBooleanValuesAreRejected() {
        for (Map<String, Object> body : List.<Map<String, Object>>of(
                Map.of(), Map.of("defaultAllows", false), Map.of("defaultAllow", "false"),
                Map.of("defaultAllow", 0), Map.of("defaultAllow", "true"))) {
            assertThatThrownBy(() -> controller.setDefault(body))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getHttpStatus())
                    .isEqualTo(ExceptionMessage.INVALID_INPUT.getHttpStatus());
        }
        verify(gatewayService, never()).setDefaultAllow(anyBoolean());
    }

    @Test
    void booleanValueIsPassedThrough() {
        controller.setDefault(Map.of("defaultAllow", false));
        controller.setDefault(Map.of("defaultAllow", true));

        verify(gatewayService).setDefaultAllow(false);
        verify(gatewayService).setDefaultAllow(true);
    }
}
