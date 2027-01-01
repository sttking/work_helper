package com.daquv.quvi.service.sql;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.repository.DbSourceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 이 instance 가 붙든 실행 경로를 저장된 접속 정보와 대조해, 바뀌었거나 비활성이 된 DB Source 의 경로를 닫는다.
 *
 * <p>수정·비활성화는 그 요청을 받은 instance 만 직접 evict 한다. 다른 instance 는 다음 질의에서 지문으로 알아채지만
 * ({@link ConnectionPoolCache}), 질의가 오지 않는 경로는 그 길로는 영영 안 닫힌다 — 비활성 DB Source 로 열어 둔 유휴
 * 접속이 고객 DB 에 남는다. 이 주기가 그 몫이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectionPoolSweeper {

    private final List<ConnectionPoolHolder> holders;
    private final DbSourceRepository dbConnectionRepository;

    @Scheduled(fixedDelayString = "${app.db-pool.stale-sweep-interval-ms:60000}",
            initialDelayString = "${app.db-pool.stale-sweep-interval-ms:60000}")
    public void sweep() {
        // 지문을 먼저 찍고 저장값을 나중에 읽는다 — 거꾸로면 그 사이 새 값으로 다시 만든 경로를 옛 값과 비교하게 된다.
        List<Map<Long, String>> snapshots = holders.stream()
                .map(holder -> holder.connectionPools().fingerprints())
                .toList();
        Set<Long> ids = new HashSet<>();
        snapshots.forEach(snapshot -> ids.addAll(snapshot.keySet()));
        if (ids.isEmpty()) {
            return;
        }
        Map<Long, DbSource> stored = dbConnectionRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(DbSource::getId, Function.identity()));
        for (int i = 0; i < holders.size(); i++) {
            ConnectionPoolCache<?> pools = holders.get(i).connectionPools();
            snapshots.get(i).forEach((id, fingerprint) -> pools.evictIfStale(id, fingerprint, stored.get(id)));
        }
    }
}
