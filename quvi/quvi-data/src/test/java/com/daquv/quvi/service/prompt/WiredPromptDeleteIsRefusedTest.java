package com.daquv.quvi.service.prompt;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.agent.ContextUsageService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 같은 version 의 node 배선이 가리키는 prompt 는 지워지지 않는다. 판정은 화면·agent 같은 출구가 아니라
 * prompt 삭제 자체가 들고 있어, 어느 출구로 와도 같고 출구를 건너뛰는 호출도 지우지 못한다.
 */
class WiredPromptDeleteIsRefusedTest {

    @Test
    void theCoreDeleteRefusesAPromptWiredInItsVersion() {
        PromptMain wired = PromptMain.builder().id(5L).versionId(100L).promptName("sql_agent")
                .description("qv_demo").status(PromptStatus.ACTIVE).build();
        PromptMainRepository repo = mock(PromptMainRepository.class);
        when(repo.findById(5L)).thenReturn(Optional.of(wired));
        ContextVersionResolver resolver = mock(ContextVersionResolver.class);
        when(resolver.resolve(100L)).thenReturn(100L);
        ContextUsageService usage = mock(ContextUsageService.class);
        when(usage.findPromptUsage("sql_agent", "qv_demo", 100L)).thenReturn(List.of(NodeType.SQL_AGENT));
        PromptManagementService service = new PromptManagementService(repo, mock(PromptContentHelper.class),
                resolver, mock(VersionWriteGuard.class), null, new SeedOwnership(), usage);

        assertThatThrownBy(() -> service.deletePrompt(5L, 100L))
                .isInstanceOfSatisfying(PromptWiredException.class,
                        e -> assertThat(e.nodes()).containsExactly(NodeType.SQL_AGENT));
        assertThat(wired.isActive()).as("지워지지 않았다").isTrue();
    }
}
