package com.daquv.quvi.service.sql;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-08-21 dev(test.daquv.com). Universe 2 개가 같은 DbSource 를 쓰는 배포에서
 * DB 화면(미리보기·컬럼통계·SQL 편집기)이 "이 DbSource 를 Universe 2 개가 씁니다 — 되짚기로는
 * 지목할 수 없습니다" 로 통째로 막혔다. 화면이 든 DbSource 는 애초에 그 사용자의 Universe 에서
 * 풀려 나온 것인데, 셰이핑이 그 답을 버리고 DbSource 로 되짚어 물었기 때문이다.
 *
 * <p>잠그는 주장: <b>사용자 Universe 가 그 DbSource 를 쥐고 있으면 되짚지 않는다.</b> 쥐고 있지
 * 않을 때만 되짚기로 내려간다.
 *
 * <p>판정이 이름 해소와 권한 셰이핑의 공유 자리로 옮겨 왔다 — 둘이 각자 풀면 A 의 model 이름으로
 * 편 문장에 B 의 행 규칙이 걸린다.
 */
@ExtendWith(MockitoExtension.class)
class ExecutionUniverseResolverTest {

    private static final String USER_ID = "u1";
    private static final Long CONNECTION_ID = 1L;
    private static final Long USER_UNIVERSE_ID = 41L;

    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;

    @InjectMocks private ExecutionUniverseResolver resolver;

    @Test
    @DisplayName("사용자 Universe 가 그 DbSource 를 쥐고 있으면 되짚지 않는다")
    void prefersTheUserUniverseHoldingTheConnection() {
        when(settingService.universeIdOf(USER_ID)).thenReturn(USER_UNIVERSE_ID);
        when(universeService.universeSourceIdFor(USER_UNIVERSE_ID, CONNECTION_ID)).thenReturn(100L);
        // 되짚기로 갔다면 여기서 터진다 — Universe 가 둘이라 지목할 수 없는 배포다.
        lenient().when(universeService.universeIdForDbConnection(CONNECTION_ID))
                .thenThrow(new BusinessException(ExceptionMessage.INVALID_INPUT, "지목 불가"));

        assertThat(resolver.resolve(CONNECTION_ID, USER_ID)).isEqualTo(USER_UNIVERSE_ID);
    }

    @Test
    @DisplayName("사용자 Universe 밖의 DbSource 이면 되짚기로 내려간다")
    void fallsBackToReverseLookupWhenConnectionIsOutsideUserUniverse() {
        when(settingService.universeIdOf(USER_ID)).thenReturn(USER_UNIVERSE_ID);
        when(universeService.universeSourceIdFor(USER_UNIVERSE_ID, CONNECTION_ID)).thenReturn(null);
        when(universeService.universeIdForDbConnection(CONNECTION_ID)).thenReturn(77L);

        assertThat(resolver.resolve(CONNECTION_ID, USER_ID)).isEqualTo(77L);
    }
}
