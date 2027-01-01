package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.dto.ChatVocPageDto;
import com.daquv.quvi.chat.entity.ChatVoc;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.issue.IssueService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 신고자 목록 응답은 발화 맥락·신고 내용·답변을 <b>전문 그대로</b> 싣는다.
 *          신고자에게는 신고 한 건을 따로 여는 조회 경로가 없어서(운영자 상세는 등급 문턱 뒤에
 *          있다) 이 목록이 본문의 유일한 출처다 — 여기서 본문을 빼면 신고자는 자기가 무엇을
 *          냈는지도, 무슨 답변을 받았는지도 볼 수 없다.
 *
 * Rule: VOC-C9
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatVocMyListCarriesFullTextTest {

    private static final String REPORTER = "reporter";
    private static final Long VOC_ID = 7L;
    private static final Long UNIVERSE = 5L;
    private static final String UTTERANCE = "지난달 매출 알려줘";
    private static final String CONTENT = "합계가 실제와 다릅니다. ".repeat(40);
    private static final String ANSWER = "확인 후 집계 기준을 수정했습니다. ".repeat(40);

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

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void myList_carriesUtteranceContentAndAnswerInFull() {
        UserFixtures.setAuthentication(UserFixtures.createUser(REPORTER));
        when(universeService.namesOf(any())).thenReturn(Map.of(UNIVERSE, "sales"));
        when(chatVocRepository.findByUserIdOrderByRegisteredAtDesc(eq(REPORTER), any(Pageable.class)))
                .thenReturn(onePage());
        stubText("utteranceContents", UTTERANCE);
        stubText("content", CONTENT);
        stubText("answer", ANSWER);

        ChatVocPageDto page = chatVocService.myVocs(0, 20);

        assertThat(page.content()).hasSize(1);
        ChatVocDto row = page.content().get(0);
        assertThat(row.utteranceContents()).isEqualTo(UTTERANCE);
        assertThat(row.content()).isEqualTo(CONTENT);
        assertThat(row.answer()).isEqualTo(ANSWER);
    }

    private void stubText(String field, String value) {
        when(chatTextStoreService.readBatch(any(), any(), eq(field)))
                .thenReturn(Map.of(String.valueOf(VOC_ID), value));
    }

    /**
     * 함정: 본문 조회 키는 신고 ID 의 문자열이다. ID 를 심어 두지 않으면 키가 {@code "null"} 이
     * 되어 어떤 stub 도 맞지 않고, 본문이 빠져도 통과하는 테스트가 된다. 빌더에는 ID 자리가
     * 없다(시퀀스 소관).
     */
    private static Page<ChatVoc> onePage() {
        ChatVoc voc = ChatVoc.builder()
                .userId(REPORTER)
                .universeId(UNIVERSE)
                .workflowId("wf-1")
                .sessionId("sess-1")
                .registeredAt(LocalDateTime.now())
                .build();
        ReflectionTestUtils.setField(voc, "vocId", VOC_ID);
        return new PageImpl<>(List.of(voc), PageRequest.of(0, 20), 1);
    }
}
