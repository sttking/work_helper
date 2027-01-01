package com.daquv.quvi.service.sql;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import com.daquv.quvi.dto.dbsource.ExecuteAsSettingDto;

/**
 * session 전환 대역 — 주체 전환이 관심사가 아닌 테스트가 실행기를 조립할 때 쓴다.
 *
 * <p>실물은 text_store 의 연결 설정을 본다. 그 조회를 테스트마다 다시 세우면 실행기의 다른 성질을
 * 보는 테스트가 설정 저장소의 형상에 묶인다.
 */
public final class JdbcSubjectSessions {

    private JdbcSubjectSessions() {
    }

    /** 어느 연결도 켜져 있지 않다 — 본문이 그대로 돈다. */
    public static JdbcSubjectSession off() {
        ExecuteAsSettingService settings = mock(ExecuteAsSettingService.class);
        lenient().when(settings.current(any())).thenReturn(ExecuteAsSettingDto.OFF);
        return new JdbcSubjectSession(settings);
    }
}
