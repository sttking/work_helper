package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.SemanticTableRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Unverified — DDL 로 만든 semantic table 이 import-from-db 에서 아직 보이지 않았다는 표시({@link SemanticTable#isUnverified}).
 * 표시는 Branch 에만 산다: main 이 될 version 에 표시가 남으면 merge 를 거부한다.
 */
@Service
@RequiredArgsConstructor
public class UnverifiedTables {

    private final SemanticTableRepository tableRepository;

    public List<SemanticTable> in(Long versionId) {
        return tableRepository.findByVersionIdOrderByNameAsc(versionId).stream()
                .filter(SemanticTable::isUnverified).toList();
    }

    /**
     * main 이 될 version 을 읽는다 — merge 가 반영을 마친 뒤, 커밋 전에 부른다. 반영 뒤에 보는 이유: 통째 merge·부분
     * merge·설치 흐름의 첫 import merge 가 모두 이 한 자리를 지나고, 부분 merge 의 의존 확장이 끌고 온 semantic table 도
     * 여기서는 이미 실려 있다.
     */
    public void rejectIfAny(Long newMainVersionId) {
        List<SemanticTable> unverified = in(newMainVersionId);
        if (unverified.isEmpty()) return;
        throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                "Unverified Semantic Table 은 main 에 들일 수 없습니다 — DB 에 연결한 뒤 Import Tables from DB 로 확인하세요: "
                        + String.join(", ", unverified.stream().map(SemanticTable::getName).toList()));
    }
}
