package com.daquv.quvi.service.agentcustomcontext;

import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.fixture.UserFixtures;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — custom context 의 이름(200바이트)과 skill 의 '언제 적용할까요'(1024자·4000바이트)는 컬럼 폭을 바이트로
 * 세는 DB(Oracle)에서도 저장에서 터지지 않는 길이만 받는다. 한글 이름 67자와 4바이트 문자 1001자의 적용 조건은 글자 수로는
 * 한도 안이지만 바이트로 넘으므로 안내와 함께 거절된다. 한글 적용 조건은 1024자까지 받는다.
 */
class CustomContextTextByteLimitTest {

    private static final Long VERSION = 7L;
    private AgentCustomContextService service;

    @BeforeEach
    void setUp() {
        UserFixtures.setAuthentication(UserFixtures.createAdminUser(), UserFixtures.OPERATOR_ROLES);
        ContextVersionResolver versionResolver = mock(ContextVersionResolver.class);
        when(versionResolver.resolve(any())).thenReturn(VERSION);
        service = new AgentCustomContextService(mock(AgentCustomContextRepository.class), mock(TextStoreService.class),
                mock(SettingService.class), versionResolver,
                mock(VersionWriteGuard.class), mock(CustomContextScopes.class),
                mock(SemanticNamespace.class), mock(ObjectProvider.class));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aKoreanNameOverTwoHundredBytesIsRefused() {
        assertThatThrownBy(() -> createSkill("가".repeat(67), "재고를 묻는 질문이면"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이름은 UTF-8 200바이트");
        assertThat(messageOf(() -> createSkill("가".repeat(66), "재고를 묻는 질문이면"))).doesNotContain("바이트");
    }

    @Test
    void aWhenToApplyOverTenTwentyFourCharactersIsRefused() {
        assertThatThrownBy(() -> createSkill("재고 조회", "가".repeat(1025)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("'언제 적용할까요'는 1024자");
        assertThat(messageOf(() -> createSkill("재고 조회", "가".repeat(1024)))).doesNotContain("언제 적용할까요");
    }

    @Test
    void aWhenToApplyOfFourByteCharactersOverFourThousandBytesIsRefused() {
        String emoji = "\uD83D\uDCE6";
        assertThatThrownBy(() -> createSkill("재고 조회", emoji.repeat(1001)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("'언제 적용할까요'는 UTF-8 4000바이트");
        assertThat(messageOf(() -> createSkill("재고 조회", emoji.repeat(1000)))).doesNotContain("언제 적용할까요");
    }

    private void createSkill(String title, String description) {
        service.create(AgentCustomContextKind.SKILL, title, description, "마감 이후 값만 신뢰한다.", 0,
                VERSION, null, Set.of(NodeType.SQL_AGENT));
    }

    private static String messageOf(ThrowingCallable call) {
        Throwable thrown = catchThrowable(call);
        return thrown == null ? "" : String.valueOf(thrown.getMessage());
    }
}
