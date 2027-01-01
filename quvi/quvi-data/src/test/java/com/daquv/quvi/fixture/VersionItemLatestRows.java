package com.daquv.quvi.fixture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.dao.DataIntegrityViolationException;

import com.daquv.quvi.entity.VersionItemLatest;
import com.daquv.quvi.repository.VersionItemLatestRepository;

/**
 * 마지막 건 표시를 map({@code "{사슬}/{항목 hash}"} → 건 id)에 두는 {@link VersionItemLatestRepository}. 잠그는 읽기는 그냥 읽기다.
 * 옮기기는 행이 없거나 더 큰 이름이 이미 있으면 0, 넣기는 행이 있으면 기본키 충돌로 던진다.
 */
public final class VersionItemLatestRows {

    private VersionItemLatestRows() {
    }

    public static VersionItemLatestRepository inMemory() {
        return inMemory(new ConcurrentHashMap<>());
    }

    public static VersionItemLatestRepository inMemory(Map<String, String> rows) {
        VersionItemLatestRepository repository = mock(VersionItemLatestRepository.class);
        lenient().when(repository.entryIdOf(anyString(), anyString()))
                .thenAnswer(i -> Optional.ofNullable(rows.get(key(i.getArgument(0), i.getArgument(1)))));
        lenient().when(repository.existsByVersionChainAndItemHash(anyString(), anyString()))
                .thenAnswer(i -> rows.containsKey(key(i.getArgument(0), i.getArgument(1))));
        lenient().when(repository.lock(anyString(), anyString())).thenAnswer(i -> {
            String chain = i.getArgument(0);
            String hash = i.getArgument(1);
            String entryId = rows.get(key(chain, hash));
            return entryId == null ? Optional.empty()
                    : Optional.of(VersionItemLatest.builder().versionChain(chain).itemHash(hash).entryId(entryId).build());
        });
        lenient().when(repository.advance(anyString(), anyString(), anyString())).thenAnswer(i -> {
            String entryId = i.getArgument(2);
            boolean[] moved = {false};
            rows.computeIfPresent(key(i.getArgument(0), i.getArgument(1)), (k, current) -> {
                moved[0] = current.compareTo(entryId) < 0;
                return moved[0] ? entryId : current;
            });
            return moved[0] ? 1 : 0;
        });
        lenient().when(repository.insert(anyString(), anyString(), anyString())).thenAnswer(i -> {
            if (rows.putIfAbsent(key(i.getArgument(0), i.getArgument(1)), i.getArgument(2)) != null) {
                throw new DataIntegrityViolationException("pk_quvi_version_item_latest");
            }
            return 1;
        });
        lenient().when(repository.pointersOf(anyString(), any())).thenAnswer(i -> {
            String chain = i.getArgument(0);
            Collection<String> hashes = i.getArgument(1);
            return hashes.stream().filter(h -> rows.containsKey(key(chain, h)))
                    .map(h -> pointer(h, rows.get(key(chain, h)))).toList();
        });
        lenient().when(repository.pointersOf(anyString())).thenAnswer(i -> {
            String prefix = i.<String>getArgument(0) + "/";
            return rows.entrySet().stream().filter(e -> e.getKey().startsWith(prefix))
                    .map(e -> pointer(e.getKey().substring(prefix.length()), e.getValue())).toList();
        });
        return repository;
    }

    private static String key(String chain, String hash) {
        return chain + "/" + hash;
    }

    private static VersionItemLatestRepository.Pointer pointer(String hash, String entryId) {
        return new VersionItemLatestRepository.Pointer() {
            @Override
            public String getItemHash() {
                return hash;
            }

            @Override
            public String getEntryId() {
                return entryId;
            }
        };
    }
}
