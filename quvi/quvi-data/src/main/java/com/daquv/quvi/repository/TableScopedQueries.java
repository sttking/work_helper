package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.util.InListChunks;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * 한 version 의 semantic table id 목록으로 semantic column·Access Rule 을 읽는 자리 — id 목록은 version 의 table 수만큼
 * 커질 수 있어 {@code IN (...)} 을 {@link InListChunks} 로 자른다.
 *
 * <p>함정: 이 자리를 우회해 repository 의 {@code findByVersionIdAndTableIdIn…} 에 table id 전량을 넘기면 table 이
 * 1000개를 넘는 version 에서 Oracle 이 실패한다.
 */
public final class TableScopedQueries {

    private TableScopedQueries() {
    }

    /** name asc — 빈 {@code tableIds} 면 repository 를 부르지 않는다. */
    public static List<SemanticColumn> columns(SemanticColumnRepository repository, Long versionId,
                                               Collection<Long> tableIds) {
        List<SemanticColumn> columns = InListChunks.query(tableIds,
                chunk -> repository.findByVersionIdAndTableIdInOrderByNameAsc(versionId, chunk));
        // 청크마다 따로 정렬돼 오므로 합친 뒤 다시 맞춘다. 청크 하나면 DB collation 의 순서를 그대로 둔다
        // (Java 정렬은 대소문자 순서가 DB 와 다를 수 있다).
        if (tableIds.size() > InListChunks.SIZE) {
            columns.sort(Comparator.comparing(SemanticColumn::getName, Comparator.nullsLast(Comparator.naturalOrder())));
        }
        return columns;
    }

    /** accessRuleId asc — 빈 {@code tableIds} 면 repository 를 부르지 않는다. */
    public static List<SemanticAccessRule> accessRules(SemanticAccessRuleRepository repository, Long versionId,
                                                       Collection<Long> tableIds) {
        List<SemanticAccessRule> rules = InListChunks.query(tableIds,
                chunk -> repository.findByVersionIdAndTableIdInOrderByAccessRuleIdAsc(versionId, chunk));
        if (tableIds.size() > InListChunks.SIZE) {
            rules.sort(Comparator.comparing(SemanticAccessRule::getAccessRuleId,
                    Comparator.nullsLast(Comparator.naturalOrder())));
        }
        return rules;
    }
}
