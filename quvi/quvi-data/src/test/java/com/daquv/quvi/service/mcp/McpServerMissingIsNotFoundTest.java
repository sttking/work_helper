package com.daquv.quvi.service.mcp;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.mcp.oauth.OAuthDiscoveryService;
import com.daquv.quvi.service.atrest.SecretCipher;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — 없는 MCP Server id 는 조회든 OAuth client secret 저장이든 NOT_FOUND(404) 로 답한다.
 * 같은 모듈의 없는 MCP Server Version 과 같은 답이고, 400 으로 떨어지지 않는다.
 */
class McpServerMissingIsNotFoundTest {

    private final RemoteMcpServerRepository repository = mock(RemoteMcpServerRepository.class);
    private final RemoteMcpServerService service = new RemoteMcpServerService(repository,
            mock(McpUserGrantRepository.class), mock(McpAuthStateRepository.class), mock(OAuthDiscoveryService.class),
            mock(SecretCipher.class), mock(ApplicationEventPublisher.class));

    @Test
    void missingServerIsNotFound() {
        when(repository.findById(42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findById(42L))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_FOUND);
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                });
        assertThatThrownBy(() -> service.setOauthClientSecret(42L, "s3cret"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getExceptionMessage())
                                .isEqualTo(ExceptionMessage.NOT_FOUND));
    }
}
