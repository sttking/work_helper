package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.issue.IssueService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 한 페이지를 그리는 데 드는 본문 조회 횟수는 페이지 크기와 무관하게 고정
 *          (본문 필드 수)이다. 행마다 읽으면 페이지 크기가 그대로 조회 횟수에 곱해진다 — 신고자의 목록이 각 신고의
 *          대화를 Issue 에서 읽어 오는 것도 페이지당 한 번이다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatVocListTextReadsAreBoundedTest {

    /** 신고 한 건이 들고 있는 긴 텍스트 필드 수 — 발화 맥락·신고 내용·옮기기 전의 답변. */
    private static final int TEXT_FIELDS_PER_REPORT = 3;

    private static final Long UNIVERSE = 5L;
    private static final String REPORTER = "reporter";

    @Mock
    private ChatVocRepository chatVocRepository;

    @Mock
    private ChatTextStoreService chatTextStoreService;

    @Mock
    private SettingService settingService;

    @Mock
    private UniverseService universeService;

    @Mock
    private IssueService issueService;

    @InjectMocks
    private ChatVocService chatVocService;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createUser(REPORTER), Set.of());
        when(universeService.namesOf(any())).thenReturn(Map.of());
        when(chatTextStoreService.readBatch(any(), any(), any())).thenReturn(Map.of());
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 20, 200})
    void textReadsDoNotGrowWithPageSize(int pageSize) {
        when(chatVocRepository.findByUserIdOrderByRegisteredAtDesc(any(), any())).thenReturn(pageOf(pageSize));

        chatVocService.myVocs(0, pageSize);

        verify(chatTextStoreService, times(TEXT_FIELDS_PER_REPORT))
                .readBatch(any(ChatTextStoreEntityType.class), any(), any());
        verify(chatTextStoreService, never()).read(any(), any(), any());
        verify(issueService, times(1)).vocConversations(any());
    }

    private static Page<ChatVoc> pageOf(int rows) {
        List<ChatVoc> content = IntStream.range(0, rows)
                .mapToObj(i -> ChatVoc.builder()
                        .userId(REPORTER)
                        .universeId(UNIVERSE)
                        .workflowId("wf-" + i)
                        .sessionId("sess-" + i)
                        .registeredAt(LocalDateTime.now())
                        .build())
                .toList();
        return new PageImpl<>(content, PageRequest.of(0, rows), rows);
    }
}
