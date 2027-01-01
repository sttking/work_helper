package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExprComments;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.sl.SemanticContextListDto;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.TableScopedQueries;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.agent.NodeContextView;
import com.daquv.quvi.service.agent.NodeContextViewService;

import lombok.RequiredArgsConstructor;

/** 한 version 의 Semantic Context 와, 그것과 Semantic Layer 사이의 인용을 양쪽으로 읽는다. */
@Service
@RequiredArgsConstructor
public class SemanticContextQueryService {

    private final SemanticContexts semanticContexts;
    private final CustomContextCitations customContextCitations;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final NodeContextViewService nodeContextViewService;
    private final ContextVersionResolver versionResolver;

    @Transactional(readOnly = true)
    public SemanticContextListDto list(Long versionId) {
        List<AgentCustomContext> items = semanticContexts.list(versionId);
        if (items.isEmpty()) {
            return new SemanticContextListDto(List.of(), null);
        }

        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        List<Long> tableIds = tables.stream().map(SemanticTable::getTableId).toList();
        List<SemanticColumn> columns = tableIds.isEmpty()
                ? List.of()
                : TableScopedQueries.columns(columnRepository, versionId, tableIds);
        if (!columns.isEmpty()) columnDescriptionHelper.populate(columns);
        List<SemanticExpression> expressions = expressionRepository.findByVersionIdOrderByExpressionIdAsc(versionId);
        List<SemanticJoin> joins = joinRepository.findByVersionIdOrderByNameAsc(versionId);
        DescriptionCitationChecker.Catalog catalog = DescriptionCitationChecker.Catalog.of(tables, columns,
                expressions.stream().map(SemanticExpression::getName).toList(),
                joins.stream().map(SemanticJoin::getName).toList(),
                items.stream().filter(i -> SemanticContexts.isCitableKind(i.getKind()))
                        .map(AgentCustomContext::getTitle).toList());

        List<Text> texts = citingTexts(versionId, tables, columns, expressions, joins);
        Map<Long, String> bodies = new HashMap<>();
        for (Text t : texts) {
            if (t.contextId() != null) bodies.put(t.contextId(), t.text());
        }

        List<SemanticContextListDto.Item> out = new ArrayList<>();
        for (AgentCustomContext item : items) {
            String body = bodies.getOrDefault(item.getId(), "");
            out.add(new SemanticContextListDto.Item(
                    item.getId(),
                    item.getKind().name(),
                    item.getTitle(),
                    item.getDescription(),
                    item.isActive(),
                    item.getOwnerKey(),
                    item.getAgentTypes().stream().map(Enum::name).toList(),
                    item.getNodes().stream().map(Enum::name).toList(),
                    body,
                    citations(body, catalog),
                    citedBy(item, texts, catalog)));
        }
        return new SemanticContextListDto(out, applicability(versionId));
    }

    // node 카드의 읽기를 그대로 쓴다 — 따로 풀면 두 화면이 같은 SQL_AGENT 에 다른 답을 낸다.
    private SemanticContextListDto.Applicability applicability(Long versionId) {
        NodeContextView.CustomContext cc = nodeContextViewService.view(versionResolver.universeOf(versionId), versionId,
                NodeType.SQL_AGENT, null, null).customContext();
        return new SemanticContextListDto.Applicability(cc.slot(), cc.skillPull());
    }

    private static List<SemanticContextListDto.Citation> citations(String body,
                                                                   DescriptionCitationChecker.Catalog catalog) {
        Set<String> names = new LinkedHashSet<>();
        for (DescriptionCitations.Citation c : DescriptionCitations.parse(body)) names.add(c.target());
        List<SemanticContextListDto.Citation> out = new ArrayList<>();
        for (String name : names) {
            DescriptionCitationChecker.Target target = catalog.target(name);
            out.add(new SemanticContextListDto.Citation(name,
                    target.kind() == null ? null : target.kind().name(), target.status().name()));
        }
        return out;
    }

    // 같은 이름의 Expression·Join 이 있으면 그 인용은 그것을 가리킨다 — 이 항목을 인용한 것으로 세지 않는다. memory 는
    // 인용이 가리킬 수 없어 catalog 에 없으니 늘 비어 있다.
    private static List<SemanticContextListDto.CitedBy> citedBy(AgentCustomContext item, List<Text> texts,
                                                                DescriptionCitationChecker.Catalog catalog) {
        String title = item.getTitle();
        if (catalog.target(title).kind() != DescriptionCitationChecker.TargetKind.CONTEXT) return List.of();
        List<SemanticContextListDto.CitedBy> out = new ArrayList<>();
        for (Text t : texts) {
            if (item.getId().equals(t.contextId())) continue;
            if (DescriptionCitations.citesName(t.text(), title)) {
                out.add(new SemanticContextListDto.CitedBy(t.kind(), t.id(), t.name()));
            }
        }
        return out;
    }

    /** @param contextId custom context 본문이면 그 id, 아니면 null */
    private record Text(String kind, Long id, String name, String text, Long contextId) {}

    private List<Text> citingTexts(Long versionId, List<SemanticTable> tables, List<SemanticColumn> columns,
                                   List<SemanticExpression> expressions, List<SemanticJoin> joins) {
        List<Text> out = new ArrayList<>();
        Map<Long, SemanticTable> tableById = new HashMap<>();
        for (SemanticTable m : tables) {
            tableById.put(m.getTableId(), m);
            out.add(new Text("TABLE", m.getTableId(), SemanticIdentityHelper.forTable(m), m.getDescription(), null));
        }
        for (SemanticColumn e : columns) {
            SemanticTable owner = tableById.get(e.getTableId());
            String name = (owner == null ? "" : SemanticIdentityHelper.forTable(owner) + ".")
                    + SemanticIdentityHelper.forColumn(e);
            out.add(new Text("COLUMN", e.getColumnId(), name, e.getDescription(), null));
        }
        for (SemanticExpression x : expressions) {
            out.add(new Text("EXPRESSION", x.getExpressionId(), x.getName(), ExprComments.text(x.getExpr()), null));
        }
        for (SemanticJoin j : joins) {
            out.add(new Text("JOIN", j.getJoinId(), j.getName(), ExprComments.text(j.getExpr()), null));
        }
        for (CustomContextCitations.Item c : customContextCitations.universeItems(versionId)) {
            out.add(new Text(c.kind().name(), c.id(), c.title(), c.body(), c.id()));
        }
        return out;
    }
}
