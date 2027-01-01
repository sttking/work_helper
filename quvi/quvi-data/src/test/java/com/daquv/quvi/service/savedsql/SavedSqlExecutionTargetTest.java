package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 저장된 SQL 은 <b>저장 시점의 소스</b>로 실행된다. 사용자가 지금 어느 Universe 에
 * 서 있는지는 보지 않는다.
 *
 * <p>이 서비스는 SQL 을 직접 돌리지 않고 <b>어느 소스로 갈지만 답한다</b> — 저장물을 대신 실행하는
 * 소비자가 그 답을 받아 자기 실행 경로로 간다. 그래서 여기서 보는 것은 해소된 연결이다.
 *
 * <p>저장물의 SQL 은 그 소스의 물리 이름으로 쓰여 있다. 실행 시점에 "이 사용자의 연결" 로 다시 풀면,
 * 사용자가 Universe 를 갈아탄 뒤에는 없는 테이블로 실패하거나 — 더 나쁘게 — 이름이 우연히 같은 다른
 * 데이터가 나온다.
 *
 * <p>좌표가 없는 행(좌표 도입 이전의 행, 저장 시점에 소스가 여럿이던 행)은 저장물 자신의 Universe 에서
 * 유도한다 — DB Source 가 하나면 그 소스로 가고, 아니면 거절한다. 여는 사람의 설정에서 풀면 같은 저장물이
 * 사람마다 다른 소스로 간다.
 *
 * Rule: CR-I21, UNI-A1, UNI-C6, UNI-C15, UNI-I3, UNI-I7
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SavedSqlExecutionTargetTest {

    private static final Long BOOKMARK_ID = 77L;
    private static final Long UNIVERSE_ID = 3L;
    private static final Long BINDING_SAVED = 41L;
    private static final String USER = "u1";
    private static final String SQL = "SELECT 1 FROM orders";

    @Mock private SavedSqlRepository bookmarkRepository;
    @Mock private FormatFieldResolver formatFieldResolver;
    @Mock private TextStoreService textStoreService;
    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;
    @Mock private SelfStandingSqlGuard selfStandingSqlGuard;
    @Mock private DbBrowseService dbBrowseService;

    @InjectMocks private SavedSqlBindingService service;

    private final DbSource saved = connection(10L);

    @BeforeEach
    void setUp() {
        when(universeService.dbConnectionForBinding(BINDING_SAVED)).thenReturn(Optional.of(saved));
        when(universeService.universeIdOfBinding(BINDING_SAVED)).thenReturn(UNIVERSE_ID);
    }

    @Test
    @DisplayName("저장 시점 좌표가 있으면 그 소스로 간다 — 지금 사용자의 연결이 달라도")
    void storedCoordinateWins() {
        givenBookmark(UNIVERSE_ID, BINDING_SAVED);

        assertThat(service.resolveExecutionTarget(BOOKMARK_ID, USER))
                .as("사용자가 Universe 를 갈아탄 뒤에도 저장물은 저장된 소스로 돌아야 한다")
                .isSameAs(saved);
    }

    @Test
    @DisplayName("좌표가 없는 행은 저장물 자신의 Universe 에서 유도한다 — DB Source 가 하나면 그 소스로")
    void withoutCoordinateRunsAtTheSoleSourceOfItsOwnUniverse() {
        givenBookmark(UNIVERSE_ID, null);
        when(universeService.findSoleDbBindingIdForUniverse(UNIVERSE_ID)).thenReturn(BINDING_SAVED);

        assertThat(service.resolveExecutionTarget(BOOKMARK_ID, USER))
                .as("좌표 도입 이전의 행은 소스가 하나이던 시절에 저장됐다 — 그 유도가 정답이라 다시 돌 수 있어야 한다")
                .isSameAs(saved);
    }

    @Test
    @DisplayName("좌표가 없고 그 Universe 의 DB Source 가 하나가 아니면 거절한다")
    void withoutCoordinateIsRefusedWhenItsUniverseHasSeveralSources() {
        givenBookmark(UNIVERSE_ID, null);
        when(universeService.findSoleDbBindingIdForUniverse(UNIVERSE_ID)).thenReturn(null);

        assertThatThrownBy(() -> service.resolveExecutionTarget(BOOKMARK_ID, USER))
                .as("소스가 여럿이면 어느 것도 추측이다 — 고르면 같은 저장물이 다른 수를 보인다")
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("다시 저장");
    }

    @Test
    @DisplayName("좌표가 그 Universe 의 소스가 아니면 유도로 내려가지 않고 멈춘다")
    void coordinateOutsideItsUniverseIsRefused() {
        givenBookmark(UNIVERSE_ID, BINDING_SAVED);
        when(universeService.universeIdOfBinding(BINDING_SAVED)).thenReturn(999L);

        assertThatThrownBy(() -> service.resolveExecutionTarget(BOOKMARK_ID, USER))
                .as("조용히 다른 DB 로 가느니 무엇이 어긋났는지 말하고 멈춘다")
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("실행 좌표");
    }

    @Test
    @DisplayName("좌표가 가리키는 소스가 비활성이면 거부한다 — 유도 경로와 같은 신호")
    void inactiveSourceIsRefused() {
        givenBookmark(UNIVERSE_ID, BINDING_SAVED);
        DbSource inactive = connection(10L);
        ReflectionTestUtils.setField(inactive, "status", DbSource.STATUS_DEACTIVE);
        when(universeService.dbConnectionForBinding(BINDING_SAVED)).thenReturn(Optional.of(inactive));

        assertThatThrownBy(() -> service.resolveExecutionTarget(BOOKMARK_ID, USER))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("message", ExceptionMessage.DB_CONNECTION_INACTIVE.getMessage());
    }

    @Test
    @DisplayName("incident 2026-08-21 — 지목받은 좌표를 저장에 그대로 박는다 (다중 소스의 막다른 길)")
    void designatedCoordinateIsStoredOnSave() {
        when(settingService.requireUniverseIdOf(USER)).thenReturn(UNIVERSE_ID);
        // 유도는 소스가 여럿이면 답을 안 낸다 — 지목이 없으면 여기서 좌표 없는 행이 만들어진다.
        when(universeService.findSoleDbBindingIdForUniverse(UNIVERSE_ID)).thenReturn(null);
        when(bookmarkRepository.save(any())).thenAnswer(inv -> {
            SavedSql b = inv.getArgument(0);
            ReflectionTestUtils.setField(b, "bookmarkId", BOOKMARK_ID);
            return b;
        });

        service.save(saveRequest(BINDING_SAVED), USER);

        ArgumentCaptor<SavedSql> stored = ArgumentCaptor.forClass(SavedSql.class);
        verify(bookmarkRepository).save(stored.capture());
        assertThat(stored.getValue().getUniverseSourceId())
                .as("지목 입구가 없으면 다중 소스 범위는 실행 불가능한 행만 쌓고, 다시 저장해도 같다")
                .isEqualTo(BINDING_SAVED);
    }

    @Test
    @DisplayName("저장이 만든 행은 좌표 바로잡기를 기다리지 않는다 — 기본 소스에 박혀도 저장이 정한 그 좌표에서 돈다")
    void savedRowIsNotLeftForTheCoordinateRepair() {
        when(settingService.requireUniverseIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(bookmarkRepository.save(any())).thenAnswer(inv -> {
            SavedSql b = inv.getArgument(0);
            ReflectionTestUtils.setField(b, "bookmarkId", BOOKMARK_ID);
            return b;
        });

        service.save(saveRequest(BINDING_SAVED), USER);

        ArgumentCaptor<SavedSql> saved = ArgumentCaptor.forClass(SavedSql.class);
        verify(bookmarkRepository).save(saved.capture());
        assertThat(saved.getValue().getCoordinateChecked())
                .as("바로잡기는 좌표를 정해 저장하기 전의 행만 옮긴다 — 지금 저장한 행이 다시 유도되면 Data Endpoint 에서"
                        + " 복사한 좌표나 그 turn 이 돈 소스를 잃는다")
                .isTrue();
    }

    @Test
    @DisplayName("남의 범위 binding 을 지목하면 저장을 거부한다")
    void designatedCoordinateOutsideTheUsersUniverseIsRefused() {
        when(settingService.requireUniverseIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(universeService.universeIdOfBinding(BINDING_SAVED)).thenReturn(999L);

        assertThatThrownBy(() -> service.save(saveRequest(BINDING_SAVED), USER))
                .as("DB 제약도 타입도 이것을 잡지 않는다 — 여기서 막지 않으면 범위 밖 소스를 가리킨 채 남는다")
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("지목한 실행 좌표");
    }

    private static SavedSqlBindingSaveRequest saveRequest(Long designated) {
        SavedSqlBindingSaveRequest request = new SavedSqlBindingSaveRequest();
        request.setSqlTemplate(SQL);
        request.setOriginalSql(SQL);
        request.setUniverseSourceId(designated);
        return request;
    }

    private void givenBookmark(Long universeId, Long bindingId) {
        SavedSql bookmark = SavedSql.builder()
                .userId(USER).universeId(universeId).universeSourceId(bindingId).build();
        ReflectionTestUtils.setField(bookmark, "bookmarkId", BOOKMARK_ID);
        when(bookmarkRepository.findByBookmarkIdAndUserId(BOOKMARK_ID, USER))
                .thenReturn(Optional.of(bookmark));
    }

    private static DbSource connection(Long id) {
        return DbSource.builder().id(id).status(DbSource.STATUS_ACTIVE).build();
    }

}
