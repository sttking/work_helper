package com.daquv.quvi.fixture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import com.daquv.quvi.entity.ProspectorWatermark;
import com.daquv.quvi.repository.ProspectorWatermarkRepository;

/** 읽은 자리를 map 에 두는 {@link ProspectorWatermarkRepository} — findByUniverseIdAndUserId·move·insert 만 답한다. */
public final class ProspectorWatermarkRows {

    private ProspectorWatermarkRows() {
    }

    public static ProspectorWatermarkRepository inMemory() {
        return inMemory(row -> { });
    }

    /** {@code onWrite} 는 쓰기마다 불린다 — 쓰기 횟수를 세는 테스트가 쓴다. */
    public static ProspectorWatermarkRepository inMemory(Consumer<ProspectorWatermark> onWrite) {
        Map<String, LocalDateTime> rows = new HashMap<>();
        ProspectorWatermarkRepository repository = mock(ProspectorWatermarkRepository.class);
        lenient().when(repository.findByUniverseIdAndUserId(any(), any())).thenAnswer(i -> {
            Long universeId = i.getArgument(0);
            String userId = i.getArgument(1);
            return Optional.ofNullable(rows.get(key(universeId, userId)))
                    .map(at -> ProspectorWatermark.builder().universeId(universeId).userId(userId).readAt(at).build());
        });
        lenient().when(repository.move(any(), any(), any())).thenAnswer(i -> {
            String key = key(i.getArgument(0), i.getArgument(1));
            if (!rows.containsKey(key)) return 0;
            return write(rows, key, i.getArgument(0), i.getArgument(1), i.getArgument(2), onWrite);
        });
        lenient().when(repository.insert(any(), any(), any())).thenAnswer(i -> write(rows, key(i.getArgument(0),
                i.getArgument(1)), i.getArgument(0), i.getArgument(1), i.getArgument(2), onWrite));
        return repository;
    }

    private static int write(Map<String, LocalDateTime> rows, String key, Long universeId, String userId,
                             LocalDateTime at, Consumer<ProspectorWatermark> onWrite) {
        rows.put(key, at);
        onWrite.accept(ProspectorWatermark.builder().universeId(universeId).userId(userId).readAt(at).build());
        return 1;
    }

    private static String key(Long universeId, String userId) {
        return universeId + ":" + userId;
    }
}
