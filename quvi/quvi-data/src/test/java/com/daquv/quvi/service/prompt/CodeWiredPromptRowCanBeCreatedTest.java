package com.daquv.quvi.service.prompt;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.PromptCreateRequestDto;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.agent.ContextUsageService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.EnumSet;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 코드가 배선 없이 이름으로 부르는 prompt 는 모두 이 배포의 행을 만들 수 있다. 이름 검사가 하나라도
 * 막으면 그 이름은 "배포 행이 있으면 그것을 읽는다" 가 영영 닿지 않아 배포가 다를 방법이 없다.
 */
class CodeWiredPromptRowCanBeCreatedTest {

    @ParameterizedTest
    @ValueSource(strings = {"prospector", "side_question", "setup_suggest_questions"})
    void aDeploymentCanCreateARowUnderEveryCodeWiredName(String promptName) {
        PromptMainRepository repo = mock(PromptMainRepository.class);
        when(repo.findByVersionIdAndPromptNameAndDescription(anyLong(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(repo.save(any(PromptMain.class))).thenAnswer(inv -> inv.getArgument(0));
        ContextVersionResolver resolver = mock(ContextVersionResolver.class);
        when(resolver.resolve(100L)).thenReturn(100L);
        ContextScopeService scopes = mock(ContextScopeService.class);
        when(scopes.scopeOf(any(), anyLong(), anyString()))
                .thenReturn(EnumSet.noneOf(AgentType.class));
        PromptManagementService service = new PromptManagementService(repo, mock(PromptContentHelper.class),
                resolver, mock(VersionWriteGuard.class), scopes, new SeedOwnership(),
                mock(ContextUsageService.class));

        PromptCreateRequestDto request = new PromptCreateRequestDto();
        request.setPromptName(promptName);
        request.setDescription("system");
        request.setContent("body");

        assertThat(service.createPrompt(request, 100L).getName()).isEqualTo(promptName);
    }
}
