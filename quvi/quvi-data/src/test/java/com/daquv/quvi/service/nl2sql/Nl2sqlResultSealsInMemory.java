package com.daquv.quvi.service.nl2sql;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.daquv.quvi.entity.Nl2sqlResult;
import com.daquv.quvi.repository.Nl2sqlResultRepository;

/**
 * NL2SQL 결과 행과 그 봉인 표시만 메모리로 흉내 낸 저장소 — 단위 테스트가 봉인을 실제로 적고 읽게 한다. 실제처럼 봉인 표시는 결과
 * 행의 UPDATE 라 행이 없으면 0 을 돌려주고 아무것도 남기지 않는다 — 행은 저장 경로({@code save})가 세운다.
 */
public final class Nl2sqlResultSealsInMemory {

    public final Nl2sqlResultRepository repository = mock(Nl2sqlResultRepository.class);
    private final Map<String, Nl2sqlResult> rows = new ConcurrentHashMap<>();
    private final Set<String> sealed = ConcurrentHashMap.newKeySet();
    private final Set<String> sealedForUsers = ConcurrentHashMap.newKeySet();
    private final Set<String> sealedForOperators = ConcurrentHashMap.newKeySet();

    public Nl2sqlResultSealsInMemory() {
        when(repository.save(any(Nl2sqlResult.class))).thenAnswer(i -> {
            Nl2sqlResult row = i.getArgument(0);
            rows.put(row.getWorkflowId(), row);
            return row;
        });
        when(repository.findByWorkflowId(anyString()))
                .thenAnswer(i -> Optional.ofNullable(rows.get(i.<String>getArgument(0))));
        when(repository.markSealed(anyString())).thenAnswer(i -> mark(sealed, i.getArgument(0)));
        when(repository.markSealedForUsers(anyString())).thenAnswer(i -> mark(sealedForUsers, i.getArgument(0)));
        when(repository.markSealedForOperators(anyString()))
                .thenAnswer(i -> mark(sealedForOperators, i.getArgument(0)));
        when(repository.existsByWorkflowIdAndSealedTrue(anyString()))
                .thenAnswer(i -> sealed.contains(i.<String>getArgument(0)));
        when(repository.existsByWorkflowIdAndSealedForUsersTrue(anyString()))
                .thenAnswer(i -> sealedForUsers.contains(i.<String>getArgument(0)));
        when(repository.existsByWorkflowIdAndSealedForOperatorsTrue(anyString()))
                .thenAnswer(i -> sealedForOperators.contains(i.<String>getArgument(0)));
    }

    public boolean sealed(String workflowId) {
        return sealed.contains(workflowId);
    }

    private int mark(Set<String> marks, String workflowId) {
        if (!rows.containsKey(workflowId)) {
            return 0;
        }
        marks.add(workflowId);
        return 1;
    }
}
