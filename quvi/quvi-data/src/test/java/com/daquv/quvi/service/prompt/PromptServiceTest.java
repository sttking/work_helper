package com.daquv.quvi.service.prompt;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.Prompt;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.context.ContextVersionResolver;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `PromptService.getByName` / `resolveContent` 의 <b>silent fallback 금지</b>.
 *
 * <p>이 서비스가 답을 못 찾았을 때 무엇을 하지 <b>않는가</b>가 이 클래스의 전부다:
 * <ul>
 *   <li><b>없으면 없다고 한다.</b> 다른 version 으로 넓히거나 default prompt 를 발급하지 않는다 —
 *       운영자가 실수로 prompt 를 지웠을 때 조용히 다른 값이 실리면 답만 달라지고 아무도 모른다.</li>
 *   <li><b>{@code description} 은 비즈니스 키의 일부다.</b> null 을 wildcard 로 취급하지 않는다 —
 *       같은 이름에 설명이 여럿인 prompt 가 정상이라, 넓히면 아무거나 하나가 실린다.</li>
 *   <li><b>본문이 빈 문자열이면 없는 것으로 친다.</b> 빈 지시로 LLM 을 호출하면 그 node 는 무엇을
 *       하는지 모르는 채 돈다.</li>
 *   <li><b>조회 좌표는 언제나 한 versionId 다.</b> {@code scope} 의 null 은 "전역"이 아니라
 *       {@link ContextVersionResolver} 가 정하는 그 행위자의 active main 이다.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
public class PromptServiceTest {

    private static final String NAME = "schema_linking";
    private static final String DESCRIPTION = "Select relevant tables";
    private static final Long MAIN_VERSION = 7L;
    private static final Long BRANCH_VERSION = 42L;

    @Mock
    private PromptMainRepository mainRepo;

    @Mock
    private PromptContentHelper promptContentHelper;

    @Mock
    private ContextVersionResolver versionResolver;

    /** 태그는 이 테스트의 관심사가 아니다 — 빈 set 으로 답하게만 둔다. */
    @Mock
    private ContextScopeService contextScopeService;

    @InjectMocks
    private PromptService promptService;

    private PromptMain mainPrompt;

    @BeforeEach
    public void setUp() {
        lenient().when(contextScopeService.scopeOf(any(), any(), any())).thenReturn(Set.of());
        mainPrompt = PromptMain.builder()
                .id(1L)
                .versionId(MAIN_VERSION)
                .promptName(NAME)
                .description(DESCRIPTION)
                .status(PromptStatus.ACTIVE)
                .createdAt(LocalDateTime.now())
                .build();
    }

    private void resolvesTo(Long scope, Long versionId) {
        when(versionResolver.resolve(scope)).thenReturn(versionId);
    }

    @Test
    public void testGetByName_NullScope_ResolvesToActiveMain() {
        resolvesTo(null, MAIN_VERSION);
        when(mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                MAIN_VERSION, NAME, DESCRIPTION, PromptStatus.ACTIVE))
                .thenReturn(Optional.of(mainPrompt));

        Optional<Prompt> result = promptService.getByName(NAME, DESCRIPTION, null);

        assertThat(result).isPresent();
        assertThat(result.get().getPromptId()).isEqualTo(1L);
        verify(mainRepo).findByVersionIdAndPromptNameAndDescriptionAndStatus(
                MAIN_VERSION, NAME, DESCRIPTION, PromptStatus.ACTIVE);
    }

    @Test
    public void testGetByName_BranchScope_QueriesThatVersion() {
        PromptMain branchRow = PromptMain.builder()
                .id(2L).versionId(BRANCH_VERSION).promptName(NAME).description(DESCRIPTION)
                .status(PromptStatus.ACTIVE).createdAt(LocalDateTime.now()).build();
        resolvesTo(BRANCH_VERSION, BRANCH_VERSION);
        when(mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                BRANCH_VERSION, NAME, DESCRIPTION, PromptStatus.ACTIVE))
                .thenReturn(Optional.of(branchRow));

        Optional<Prompt> result = promptService.getByName(NAME, DESCRIPTION, BRANCH_VERSION);

        assertThat(result).isPresent();
        assertThat(result.get().getPromptId()).isEqualTo(2L);
        assertThat(result.get().getVersionId()).isEqualTo(BRANCH_VERSION);
    }

    @Test
    public void testGetByName_NotFound_ReturnsEmpty() {
        resolvesTo(null, MAIN_VERSION);
        when(mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                MAIN_VERSION, NAME, DESCRIPTION, PromptStatus.ACTIVE))
                .thenReturn(Optional.empty());

        assertThat(promptService.getByName(NAME, DESCRIPTION, null)).isEmpty();
    }

    @Test
    public void testGetByName_NullName_ReturnsEmpty() {
        assertThat(promptService.getByName(null, DESCRIPTION, null)).isEmpty();
    }

    @Test
    public void testGetByName_NullDescription_ReturnsEmpty() {
        // description 은 비즈니스 키의 일부 — null fallback 금지 (silent fallback 방지).
        assertThat(promptService.getByName(NAME, null, null)).isEmpty();
    }

    @Test
    public void testResolveContent_FoundAndContentNonEmpty_ReturnsContent() {
        resolvesTo(null, MAIN_VERSION);
        when(mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                MAIN_VERSION, NAME, DESCRIPTION, PromptStatus.ACTIVE))
                .thenReturn(Optional.of(mainPrompt));
        when(promptContentHelper.read(1L)).thenReturn("You are a SQL expert. {question}");

        assertThat(promptService.resolveContent(NAME, DESCRIPTION, null))
                .contains("You are a SQL expert. {question}");
    }

    @Test
    public void testResolveContent_EntityNotFound_ReturnsEmpty() {
        resolvesTo(null, MAIN_VERSION);
        when(mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                MAIN_VERSION, NAME, DESCRIPTION, PromptStatus.ACTIVE))
                .thenReturn(Optional.empty());

        assertThat(promptService.resolveContent(NAME, DESCRIPTION, null)).isEmpty();
    }

    @Test
    public void testResolveContent_ContentEmpty_ReturnsEmpty() {
        resolvesTo(null, MAIN_VERSION);
        when(mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                MAIN_VERSION, NAME, DESCRIPTION, PromptStatus.ACTIVE))
                .thenReturn(Optional.of(mainPrompt));
        when(promptContentHelper.read(1L)).thenReturn("");

        assertThat(promptService.resolveContent(NAME, DESCRIPTION, null)).isEmpty();
    }

    /** Purpose: property — 코드 배선 prompt 해소는 version 을 한 번만 풀고 본문 읽기에 배선 태그 읽기를 붙이지 않는다. */
    @Test
    public void testResolveCodeWiredContent_OperatorRow_ResolvesVersionOnceWithoutScopeRead() {
        resolvesTo(null, MAIN_VERSION);
        when(mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                MAIN_VERSION, NAME, "system", PromptStatus.ACTIVE))
                .thenReturn(Optional.of(mainPrompt));
        when(promptContentHelper.read(1L)).thenReturn("operator body");

        assertThat(promptService.resolveCodeWiredContent(NAME, "system", null)).contains("operator body");

        verify(versionResolver, times(1)).resolve(null);
        verify(contextScopeService, never()).scopeOf(any(), any(), any());
    }

    @Test
    public void testResolveCodeWiredContent_NoOperatorRow_ReadsProductOwnedRow() {
        PromptMain seedRow = PromptMain.builder()
                .id(5L).versionId(MAIN_VERSION).promptName(NAME).description(SeedOwnership.role("system"))
                .status(PromptStatus.ACTIVE).createdAt(LocalDateTime.now()).build();
        resolvesTo(null, MAIN_VERSION);
        when(mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                MAIN_VERSION, NAME, "system", PromptStatus.ACTIVE))
                .thenReturn(Optional.empty());
        when(mainRepo.findByVersionIdAndPromptNameAndDescriptionAndStatus(
                MAIN_VERSION, NAME, SeedOwnership.role("system"), PromptStatus.ACTIVE))
                .thenReturn(Optional.of(seedRow));
        when(promptContentHelper.read(5L)).thenReturn("seed body");

        assertThat(promptService.resolveCodeWiredContent(NAME, "system", null)).contains("seed body");
        verify(versionResolver, times(1)).resolve(null);
    }
}
