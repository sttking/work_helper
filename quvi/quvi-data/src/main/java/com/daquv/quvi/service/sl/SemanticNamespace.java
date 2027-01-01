package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 한 version 의 {@code [[이름]]} 인용이 가리키는 것들 — Expression·Join·Semantic Context Skill 은 한 이름공간이고 테이블
 * 이름(논리·물리)과도 겹칠 수 없다. 인용처럼 이름은 대소문자까지 같아야 같고, 테이블 이름만 SQL 식별자처럼 접어 본다.
 */
@Component
@RequiredArgsConstructor
public class SemanticNamespace {

    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticTableRepository tableRepository;
    private final SemanticContexts semanticContexts;

    public enum Holder {
        EXPRESSION("Expression"), JOIN("Join"), SKILL("Skill"), TABLE("테이블");

        private final String label;

        Holder(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    @Transactional(readOnly = true)
    public Set<Holder> holders(Long versionId, String name) {
        return holders(versionId, name, null, null);
    }

    /**
     * 이름을 바꾸는 항목 자신({@code self}·{@code selfId}, EXPRESSION·JOIN 만)은 빼고 본다.
     */
    // 대소문자를 접는 collation(MySQL·MSSQL 기본)에서는 대소문자만 바꾼 새 이름의 조회가 옛 이름의 자기 행을 돌려준다.
    @Transactional(readOnly = true)
    public Set<Holder> holders(Long versionId, String name, Holder self, Long selfId) {
        Set<Holder> out = EnumSet.noneOf(Holder.class);
        if (name == null) {
            return out;
        }
        if (expressionRepository.findByVersionIdAndName(versionId, name)
                .filter(e -> !(self == Holder.EXPRESSION && e.getExpressionId().equals(selfId))).isPresent()) {
            out.add(Holder.EXPRESSION);
        }
        if (joinRepository.findByVersionIdAndName(versionId, name)
                .filter(j -> !(self == Holder.JOIN && j.getJoinId().equals(selfId))).isPresent()) {
            out.add(Holder.JOIN);
        }
        if (semanticContexts.citableTitles(versionId).contains(name)) {
            out.add(Holder.SKILL);
        }
        for (SemanticTable table : tableRepository.findByVersionIdOrderByNameAsc(versionId)) {
            if (name.equalsIgnoreCase(table.getName()) || name.equalsIgnoreCase(table.getTableName())) {
                out.add(Holder.TABLE);
                break;
            }
        }
        return out;
    }

    public static String labels(Set<Holder> holders) {
        return holders.stream().map(Holder::label).collect(Collectors.joining("·"));
    }
}
