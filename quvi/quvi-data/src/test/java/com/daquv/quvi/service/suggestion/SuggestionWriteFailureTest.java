package com.daquv.quvi.service.suggestion;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SuggestionTurnRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.scheduler.LeaseService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * Purpose: refactor-safety — Suggestion 을 쓰다 text_store 가 던진 예외는 그 형 그대로 호출자에게 간다. 직렬화 실패와 함께
 * 감싸이면 DB 장애와 형이 있는 업무 오류가 형 없는 "Suggestion 을 쓰지 못했다" 가 된다.
 */
class SuggestionWriteFailureTest {

    private final TextStoreService textStoreService = mock(TextStoreService.class);
    private final SuggestionStore store = new SuggestionStore(textStoreService,
            mock(SuggestionTurnRepository.class), mock(UniverseConfigRepository.class), new ObjectMapper().registerModule(new JavaTimeModule()), mock(NamedLock.class), mock(LeaseService.class));

    private final Suggestion candidate = new Suggestion(Source.SQL_AGENT, 0, 1L, "wf-1", "u1", "EditColumn",
            Map.of("columnName", "ACCT.STAT_CD"), "ACCT.STAT_CD", "이유", null, List.of(), Status.PENDING,
            null, null, null, null, LocalDateTime.of(2026, 11, 22, 9, 0));

    @Test
    void storeFailure_reachesTheCallerUnwrapped() {
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("connection lost");
        doThrow(failure).when(textStoreService).write(any(), anyString(), anyString(), anyString());

        assertThatThrownBy(() -> store.append(candidate)).isSameAs(failure);
    }

    @Test
    void businessErrorFromTheStore_keepsItsType() {
        BusinessException failure = new BusinessException(ExceptionMessage.INTERNAL_ERROR, "store refused");
        doThrow(failure).when(textStoreService).write(any(), anyString(), anyString(), anyString());

        assertThatThrownBy(() -> store.replace(candidate)).isSameAs(failure);
    }
}
