package com.daquv.quvi.service.nl2sql;

import com.daquv.quvi.entity.Nl2sqlResultRow;
import com.daquv.quvi.repository.Nl2sqlResultRowRepository;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.util.Utf8Text;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NL2SQL 결과 행의 저장소 — 행 하나가 문자열(JSON, 봉인됐으면 봉인문) 하나다. 행 번호는 항목 안에서 0 부터 빈틈없이
 * 이어진다고 본다: page 는 {@code [offset, offset+limit)} 의 행 번호 범위로 읽는다.
 */
@Service
@RequiredArgsConstructor
public class Nl2sqlResultRowStore {

    private static final int MAX_BYTES = 4000;

    private final Nl2sqlResultRowRepository repository;

    @PersistenceContext
    private EntityManager entityManager;

    /** 계약: {@code [startRow, startRow+rows.size())} 자리에 행이 없어야 한다 — 있으면 PK 충돌로 실패한다. */
    @Transactional
    public void insert(String workflowId, int execIndex, int startRow, List<String> rows) {
        if (rows == null || rows.isEmpty()) return;
        List<Nl2sqlResultRow> chunks = new ArrayList<>();
        for (int k = 0; k < rows.size(); k++) {
            chunks.addAll(chunk(workflowId, execIndex, startRow + k, rows.get(k)));
        }
        repository.saveAll(chunks);
        entityManager.flush();
        chunks.forEach(entityManager::detach);
    }

    /** 행 번호 순. 저장된 행이 범위보다 적으면 있는 것만. */
    @Transactional(readOnly = true)
    public List<String> read(String workflowId, int execIndex, int fromRow, int limit) {
        if (limit <= 0) return List.of();
        int toRow = (int) Math.min(Integer.MAX_VALUE, (long) fromRow + limit);
        List<Nl2sqlResultRow> chunks = repository.findRange(workflowId, execIndex, fromRow, toRow);
        Map<Integer, StringBuilder> byRow = new LinkedHashMap<>();
        for (Nl2sqlResultRow c : chunks) {
            byRow.computeIfAbsent(c.getRowNo(), r -> new StringBuilder())
                    .append(c.getContent() == null ? "" : c.getContent());
            entityManager.detach(c);
        }
        List<String> out = new ArrayList<>(byRow.size());
        byRow.values().forEach(sb -> out.add(sb.toString()));
        return out;
    }

    @Transactional(readOnly = true)
    public boolean hasRows(String workflowId, int execIndex) {
        return repository.existsByWorkflowIdAndExecIndex(workflowId, execIndex);
    }

    /** 그 항목이 남긴 행 수 — 행 번호가 0 부터 빈틈없이 이어진다는 계약 위에서. */
    @Transactional(readOnly = true)
    public int storedRowCount(String workflowId, int execIndex) {
        Integer last = repository.findLastRowNo(workflowId, execIndex);
        return last == null ? 0 : last + 1;
    }

    /** 그 항목의 맨 앞 행이 at-rest 암호화 봉투인가. 행이 없으면 false. */
    @Transactional(readOnly = true)
    public boolean startsSealed(String workflowId, int execIndex) {
        List<String> head = repository.findFirstRowHead(workflowId, execIndex, SecretCipher.MARKER.length());
        return !head.isEmpty() && SecretCipher.isMarked(head.get(0));
    }

    @Transactional
    public void deleteItem(String workflowId, int execIndex) {
        repository.deleteItem(workflowId, execIndex);
    }

    /**
     * 그 turn 의 행을 많아야 {@code limit} 행만큼 지우고 지운 조각 수를 돌려준다 — 0 이면 비었다. 호출자가 조각마다
     * 커밋하며 반복한다.
     */
    @Transactional
    public int deleteSlice(String workflowId, int limit) {
        Integer execIndex = repository.findFirstExecIndex(workflowId);
        if (execIndex == null) return 0;
        int from = repository.findFirstRowNo(workflowId, execIndex);
        return repository.deleteRange(workflowId, execIndex, from, (int) Math.min(Integer.MAX_VALUE, (long) from + limit));
    }

    private static List<Nl2sqlResultRow> chunk(String workflowId, int execIndex, int rowNo, String text) {
        List<Nl2sqlResultRow> chunks = new ArrayList<>();
        String value = text == null ? "" : text;
        int seq = 0;
        int off = 0;
        // 빈 행도 한 조각을 남긴다 — 행 번호가 비면 page 범위가 어긋난다.
        do {
            int end = value.isEmpty() ? 0 : Utf8Text.prefixEndWithinBytes(value, off, MAX_BYTES);
            chunks.add(Nl2sqlResultRow.builder()
                    .workflowId(workflowId).execIndex(execIndex).rowNo(rowNo).seq(seq++)
                    .content(value.substring(off, end))
                    .build());
            off = end;
        } while (off < value.length());
        return chunks;
    }
}
