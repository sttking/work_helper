package com.daquv.quvi.service.sql;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;

import lombok.RequiredArgsConstructor;

/**
 * DB Source 의 결과 행 상한 설정 — null 이 무제한(기본)이다. 집행은 {@link ResultRowCap} 이 하고 이 서비스는 화면·설정 영역이
 * 읽고 쓰는 길이다.
 */
@Service
@RequiredArgsConstructor
public class ResultRowCapService {

    private final DbSourceRepository dbSourceRepository;

    /** 저장된 상한 — 없는 DB Source 와 무제한은 null. */
    @Transactional(readOnly = true)
    public Long current(Long dbSourceId) {
        if (dbSourceId == null) {
            return null;
        }
        return dbSourceRepository.findById(dbSourceId).map(DbSource::getResultRowCap).orElse(null);
    }

    /**
     * @param cap null 이면 무제한
     * @throws BusinessException 없는 DB Source, 또는 1 보다 작은 상한 — 아무것도 저장하지 않는다
     */
    @Transactional
    public Long save(Long dbSourceId, Long cap) {
        if (dbSourceId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "저장된 DB Source 에만 설정할 수 있습니다.");
        }
        // 0 을 무제한으로 받지 않는다 — "0 행까지" 로 읽은 사람이 무제한을 켜게 된다.
        if (cap != null && cap < 1) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "결과 행 상한은 1 이상이어야 합니다. 무제한은 값을 비워 보내십시오.");
        }
        DbSource row = dbSourceRepository.findById(dbSourceId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        row.applyResultRowCap(cap);
        dbSourceRepository.save(row);
        return cap;
    }
}
