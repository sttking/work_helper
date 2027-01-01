package com.daquv.quvi.chat.service;

import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.dto.ChatVocThreadEntry;
import com.daquv.quvi.chat.entity.ChatTextStoreEntityType;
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
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 신고자가 자기 신고를 열면 주고받은 말 전체를 보되, 답한 사람은 "운영자"로만
 *          드러나고 그 계정은 신고자에게 나가지 않는다. 신고자 표면은 고객 계정이 닿는 자리라, 여기서
 *          운영자 계정명이 새면 고객이 관리자 계정 목록을 모을 수 있다.
 *
 * Rule: VOC-C9
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ChatVocReporterSeesNoOperatorAccountTest {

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

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void operatorAccountIsHidden_reporterOwnIsKept() {
        ChatVoc voc = ChatVoc.builder().userId(REPORTER).universeId(5L).registeredAt(LocalDateTime.now()).build();
        ReflectionTestUtils.setField(voc, "vocId", 1L);
        when(chatVocRepository.findById(1L)).thenReturn(Optional.of(voc));
        when(chatTextStoreService.read(eq(ChatTextStoreEntityType.VOC), eq("1"), eq("thread")))
                .thenReturn("[{\"role\":\"OPERATOR\",\"userId\":\"admin-kim\",\"body\":\"어떤 값이요?\","
                        + "\"at\":\"2026-09-10T12:00:00\"},"
                        + "{\"role\":\"REPORTER\",\"userId\":\"reporter\",\"body\":\"120 입니다\","
                        + "\"at\":\"2026-09-10T12:05:00\"}]");
        UserFixtures.setAuthentication(UserFixtures.createUser(REPORTER));

        ChatVocDto dto = chatVocService.myVoc(1L);

        assertThat(dto.thread()).extracting(ChatVocThreadEntry::body)
                .containsExactly("어떤 값이요?", "120 입니다");
        assertThat(dto.thread()).extracting(ChatVocThreadEntry::userId)
                .doesNotContain("admin-kim");
    }
}
