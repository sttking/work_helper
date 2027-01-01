package com.daquv.quvi.service.sql;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.rule.StatementRule;
import com.daquv.quvi.service.sql.rule.StatementRules;

import lombok.RequiredArgsConstructor;

/**
 * DB Source 의 statement rule 설정 — 켜 둔 규칙 키의 집합. 꺼짐(빈 집합)이 기본이다. 집행은 {@link StatementRules#check} 가 하고
 * 이 서비스는 화면·설정 영역이 읽고 쓰는 길이다.
 */
@Service
@RequiredArgsConstructor
public class StatementRuleService {

    private final DbSourceRepository dbSourceRepository;

    /** 저장된 집합 — 없는 DB Source 는 빈 집합. */
    @Transactional(readOnly = true)
    public Set<StatementRule> current(Long dbSourceId) {
        if (dbSourceId == null) {
            return EnumSet.noneOf(StatementRule.class);
        }
        return dbSourceRepository.findById(dbSourceId).map(r -> StatementRules.parse(r.getStatementRules()))
                .orElseGet(() -> EnumSet.noneOf(StatementRule.class));
    }

    /**
     * 집합을 통째로 바꾼다.
     *
     * @throws BusinessException 없는 DB Source, 또는 제품이 정의하지 않은 키 — 아무것도 저장하지 않는다
     */
    @Transactional
    public Set<StatementRule> save(Long dbSourceId, Iterable<String> keys) {
        if (dbSourceId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "저장된 DB Source 에만 설정할 수 있습니다.");
        }
        Set<StatementRule> next = parseKeys(keys);
        DbSource row = dbSourceRepository.findById(dbSourceId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        row.applyStatementRules(StatementRules.serialize(next));
        dbSourceRepository.save(row);
        return next;
    }

    /** 요청의 키 목록 → 규칙 집합. 모르는 키는 건너뛰지 않고 거부한다 — 저장되지 않은 규칙을 켠 것으로 알면 안 된다. */
    public static Set<StatementRule> parseKeys(Iterable<String> keys) {
        Set<StatementRule> out = EnumSet.noneOf(StatementRule.class);
        Set<String> unknown = new LinkedHashSet<>();
        for (String key : keys) {
            StatementRule.ofKey(key == null ? null : key.strip()).ifPresentOrElse(out::add,
                    () -> unknown.add(String.valueOf(key)));
        }
        if (!unknown.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "알 수 없는 statement rule 키입니다: " + String.join(", ", unknown));
        }
        return out;
    }
}
