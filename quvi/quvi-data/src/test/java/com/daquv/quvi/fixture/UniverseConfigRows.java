package com.daquv.quvi.fixture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;

/**
 * Universe 설정 행을 map 에 두는 {@link UniverseConfigRepository} — findById·lockById·insertFirst·save·editRow·
 * findByProspectorEnabled·findByDriftWatchEnabled 만 답한다.
 */
public final class UniverseConfigRows {

    private UniverseConfigRows() {
    }

    public static UniverseConfigRepository inMemory(Map<Long, UniverseConfig> rows) {
        return inMemory(rows, row -> { });
    }

    /** {@code onSave} 는 저장마다 불린다 — 쓰기 횟수를 세는 테스트가 쓴다. */
    public static UniverseConfigRepository inMemory(Map<Long, UniverseConfig> rows, Consumer<UniverseConfig> onSave) {
        UniverseConfigRepository repository = mock(UniverseConfigRepository.class);
        lenient().when(repository.findById(any())).thenAnswer(i -> Optional.ofNullable(rows.get(i.<Long>getArgument(0))));
        lenient().when(repository.lockById(any())).thenAnswer(i -> Optional.ofNullable(rows.get(i.<Long>getArgument(0))));
        lenient().when(repository.insertFirst(any())).thenAnswer(i -> {
            Long universeId = i.getArgument(0);
            return rows.putIfAbsent(universeId, UniverseConfig.builder().universeId(universeId).build()) == null ? 1 : 0;
        });
        lenient().when(repository.save(any())).thenAnswer(i -> {
            UniverseConfig row = i.getArgument(0);
            rows.put(row.getUniverseId(), row);
            onSave.accept(row);
            return row;
        });
        lenient().doCallRealMethod().when(repository).editRow(any(), any());
        lenient().when(repository.findByProspectorEnabled(any())).thenAnswer(i -> rows.values().stream()
                .filter(r -> Objects.equals(r.getProspectorEnabled(), i.getArgument(0))).toList());
        lenient().when(repository.findByDriftWatchEnabled(any())).thenAnswer(i -> rows.values().stream()
                .filter(r -> Objects.equals(r.getDriftWatchEnabled(), i.getArgument(0))).toList());
        return repository;
    }
}
