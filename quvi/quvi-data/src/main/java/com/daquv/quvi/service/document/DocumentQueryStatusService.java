package com.daquv.quvi.service.document;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.repository.DocumentQueryRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class DocumentQueryStatusService {

    private final DocumentQueryRepository queryRepository;

    /** 독립 트랜잭션 — 호출측이 롤백돼도 실패 기록은 남아야 사람이 고칠 자리에 드러난다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Long documentQueryId, String status, String message) {
        queryRepository.findById(documentQueryId).ifPresent(query -> {
            query.recordRun(status, message);
            queryRepository.save(query);
        });
    }
}
