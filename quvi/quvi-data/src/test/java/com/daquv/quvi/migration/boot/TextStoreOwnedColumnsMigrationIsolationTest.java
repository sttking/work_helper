package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;

/**
 * Purpose: incident — Execute as subject 설정을 옮기다 한 연결의 행을 읽지 못하면 나머지 연결의 설정까지 되돌아가 모두 꺼짐으로
 * 읽혀, 켜져 있던 연결의 SQL 이 연결 계정의 넓은 권한으로 나갈 수 있다. 연결마다 따로 옮기고, 못 옮긴 것이 있으면 끝 표시를 세우지
 * 않는다.
 */
class TextStoreOwnedColumnsMigrationIsolationTest {

    @Test
    void aConnectionThatCannotBeReadDoesNotUndoTheOthersAndTheDoneMarkIsNotSet() {
        Set<Object> markers = new HashSet<>();
        Map<String, String> connections = new LinkedHashMap<>();
        connections.put("1", "{not json");
        connections.put("2", "{not json");
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.exists(any(TextStoreEntityType.class), anyString(), anyString())).thenReturn(false);
        when(textStore.readAllByField(any(TextStoreEntityType.class), anyString())).thenReturn(Map.of());
        when(textStore.readAllByField(TextStoreEntityType.DB_CONNECTION, TextStoreOwnedColumnsMigration.EXECUTE_AS_FIELD))
                .thenReturn(connections);
        StartupCorrections corrections = mock(StartupCorrections.class);
        doAnswer(inv -> markers.add(inv.getArgument(0))).when(corrections).markDone(anyString());

        DbSourceRepository dbSources = mock(DbSourceRepository.class);
        when(dbSources.findById(1L)).thenThrow(new IllegalStateException("cannot decrypt"));
        DbSource readable = DbSource.builder().build();
        when(dbSources.findById(2L)).thenReturn(Optional.of(readable));

        TextStoreOwnedColumnsMigration migration = new TextStoreOwnedColumnsMigration(textStore, corrections,
                mock(UserRepository.class), dbSources, mock(UniverseSourceRepository.class),
                mock(UniverseConfigRepository.class), mock(UniverseRepository.class),
                mock(PlatformTransactionManager.class));

        migration.run(null);

        assertThat(readable.getExecuteAsEnabled()).as("읽을 수 있던 연결은 옮겨진다").isTrue();
        assertThat(markers).as("못 옮긴 연결이 있으면 끝 표시를 세우지 않는다").isEmpty();
    }

    @Test
    void aFailureReadingTheConnectionListDoesNotStopStartupAndTheDoneMarkIsNotSet() {
        Set<Object> markers = new HashSet<>();
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.exists(any(TextStoreEntityType.class), anyString(), anyString())).thenReturn(false);
        when(textStore.readAllByField(any(TextStoreEntityType.class), anyString())).thenReturn(Map.of());
        when(textStore.readAllByField(TextStoreEntityType.DB_CONNECTION, TextStoreOwnedColumnsMigration.EXECUTE_AS_FIELD))
                .thenThrow(new IllegalStateException("cannot read"));
        StartupCorrections corrections = mock(StartupCorrections.class);
        doAnswer(inv -> markers.add(inv.getArgument(0))).when(corrections).markDone(anyString());

        TextStoreOwnedColumnsMigration migration = new TextStoreOwnedColumnsMigration(textStore, corrections,
                mock(UserRepository.class), mock(DbSourceRepository.class), mock(UniverseSourceRepository.class),
                mock(UniverseConfigRepository.class), mock(UniverseRepository.class),
                mock(PlatformTransactionManager.class));

        migration.run(null);

        assertThat(markers).as("목록을 읽지 못해도 기동은 계속되고 끝 표시는 서지 않는다").isEmpty();
    }
}
