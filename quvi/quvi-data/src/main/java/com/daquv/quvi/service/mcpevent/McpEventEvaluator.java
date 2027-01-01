package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.report.MaskedHeadRunner;
import com.daquv.quvi.service.sql.access.AccessDisclosure;
import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * event 조건 SQL 을 <b>한 사람의 신원으로</b> 한 번 돌린다 — Data Endpoint 와 같은 길이다: 조건이 고른 그 Universe 의 DB Source 자리
 * (그 사람의 Universe 가 아니면 돌지 않는다), 실행 시점의 Semantic Layer(main) 이름 풀이·Code Mapping·Access Rule 을 지나는 실행,
 * 그 사람에게 가린 결과. 특권 경로는 없다: 그 사람이 대화에서 못 보는 행은 여기서도 못 본다. LLM 을 부르지 않는다.
 *
 * <p>계약: 요청 스레드가 아닌 곳(확인 tick)에서도 부를 수 있다 — 부르는 동안만 그 사람의 SecurityContext 와 Request Attribute 를
 * 세우고 되돌린다.
 */
@Service
@RequiredArgsConstructor
public class McpEventEvaluator {

    /** 한 번의 확인이 들고 오는 행의 상한 — 넘는 행은 세기만 한다. "새 행마다" 의 키도 이 안에서만 본다. */
    public static final int MAX_ROWS = 1000;

    private final DbSourceService dbConnectionService;
    private final MaskedHeadRunner headRunner;
    private final UserRoleService userRoleService;

    /**
     * @param universeSourceId 조건이 고른 DB Source 자리. null 이면 그 Universe 가 든 DB Source 가 하나일 때만 그것, 아니면 거절한다
     * @param attributes       그 사람의 Request Attribute. 요청 스레드에서 부르면 null 로 두어 스레드에 선 값을 쓴다
     * @throws Unrunnable       돌릴 DB Source 자리가 없을 때 — 운영자가 고칠 문장이라 "조건 확인 실패" 의 사유로 그대로 남는다
     * @throws RuntimeException 그 밖에 실행하지 못했을 때
     */
    public McpEventJudge.Outcome run(String userId, Long universeSourceId, String boundSql,
                                     Map<String, List<String>> attributes, String workflowId) {
        return asPerson(userId, attributes, () -> {
            // 그 사람의 Universe 가 조건의 DB Source 자리의 Universe 가 아니면 여기서 거절된다 — 돌지 않는다.
            // 고르지 않은 조건을 기본 자리(첫 DB Source)로 돌리지 않는다 — 다른 소스의 테이블을 읽는 조건이 같은 이름의 테이블에서
            // 엉뚱하게 성공한다. 소스가 하나면 그것이 유도된 자리다.
            Long source = universeSourceId != null ? universeSourceId
                    : dbConnectionService.savedCoordinateForTurn(userId, null);
            if (source == null) {
                throw new Unrunnable(
                        "the condition names no DB Source and its Universe does not hold exactly one — designate the DB Source");
            }
            DbSource connection = dbConnectionService.dbSourceForTurn(userId, source)
                    .orElseThrow(() -> new Unrunnable("no DB Source is available to the subscriber"));
            return outcomeOf(headRunner.run(boundSql, connection, userId, workflowId, MAX_ROWS));
        });
    }

    static McpEventJudge.Outcome outcomeOf(MaskedHeadRunner.Held held) {
        SqlResult masked = held.head();
        return new McpEventJudge.Outcome(masked.columns().stream().map(ColumnHeader::name).toList(),
                masked.rows(), held.totalRows() > masked.rows().size() || held.sourceCut(),
                AccessNotices.build(held.accessApplied(), held.distortionContexts()),
                AccessDisclosure.of(held.accessRules()));
    }

    /**
     * {@code work} 를 그 사람의 SecurityContext 와 Request Attribute 로 돌리고, 부르던 쪽의 것을 되돌린다.
     *
     * @param attributes 요청 스레드에서 부르면 null 로 두어 스레드에 선 값을 쓴다
     * @throws AccountGone 그 사람의 계정이 없을 때 — {@code work} 는 돌지 않는다
     */
    public <T> T asPerson(String userId, Map<String, List<String>> attributes, Supplier<T> work) {
        Authentication person = userRoleService.authenticationOf(userId)
                .orElseThrow(AccountGone::new);

        SecurityContext previous = SecurityContextHolder.getContext();
        RequestAttributes previousAttributes = RequestAttributeContext.current();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(person);
        SecurityContextHolder.setContext(context);
        if (attributes != null) {
            RequestAttributeContext.set(RequestAttributes.of(attributes));
        }
        try {
            return work.get();
        } finally {
            SecurityContextHolder.setContext(previous);
            if (attributes != null) {
                if (previousAttributes == null || previousAttributes.isEmpty()) {
                    RequestAttributeContext.clear();
                } else {
                    RequestAttributeContext.set(previousAttributes);
                }
            }
        }
    }

    /** 돌리지 못한 까닭이 제품이 쓴 문장이다 — 원문을 가리는 쪽도 이 문장은 그대로 보인다. */
    public static class Unrunnable extends IllegalStateException {
        Unrunnable(String message) {
            super(message);
        }
    }

    /** 부를 신원이 없다 — 다른 실패와 갈라 받으려는 쪽만 이 타입으로 잡는다. */
    public static class AccountGone extends Unrunnable {
        AccountGone() {
            super("the subscriber's account no longer exists");
        }
    }

    /** 요청 스레드에 선 Request Attribute 를 구독에 옮겨 담을 모양으로. */
    public static Map<String, List<String>> snapshotOfCurrentAttributes() {
        RequestAttributes current = RequestAttributeContext.current();
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (current == null) return out;
        for (String name : current.names()) {
            out.put(name, current.values(name));
        }
        return out;
    }
}
