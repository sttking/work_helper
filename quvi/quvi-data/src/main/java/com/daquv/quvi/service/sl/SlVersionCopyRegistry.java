package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.DecisionExampleVersion;
import com.daquv.quvi.entity.DecisionTrainingRun;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.entity.DocumentEntry;
import com.daquv.quvi.entity.DocumentQuery;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.McpBranchPointer;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.PrSelectedEntry;
import com.daquv.quvi.entity.AnswerBranchPointer;
import com.daquv.quvi.entity.QuviBotBranchPointer;
import com.daquv.quvi.entity.QuviBotSessionState;
import com.daquv.quvi.entity.SlBranchWriter;
import com.daquv.quvi.entity.SlPrReview;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.RetrievalConfig;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.ToolMain;

import java.util.List;

/**
 * version 축을 타는 모든 테이블의 복사 처분을 한 자리에 모은다.
 *
 * <p><b>이 목록이 완전해야 하는 이유.</b> version 복사에서 빠진 테이블은 예외를 던지지 않는다 — 그냥
 * 새 version 에 그 데이터가 없다. RLS 가 branch fork/merge/partialMerge/revert 마다 통째로 사라지면서도
 * 오래 살아남은 것이 그래서다. {@code SlVersionCopyCoverageTest} 가 version_id 를 가진 엔티티 전부가
 * 여기 선언돼 있는지 강제하므로, 새 테이블을 만들고 여기 안 적으면 <b>조용한 데이터 소실이 아니라
 * 빌드 실패</b>가 된다.
 *
 * <p>선언은 "복사한다/안 한다" 가 아니라 <b>넷 중 어느 것인지</b>를 고르게 한다. 안 하는 것도 이유를
 * 적어야 통과한다.
 */
public final class SlVersionCopyRegistry {

    private SlVersionCopyRegistry() {}

    public enum Policy {
        /** {@code INSERT ... SELECT} 로 행째 복사. 논리 id 가 보존되므로 부모 참조 재작성이 없다. */
        SQL,
        /** 이 서비스가 복사하지만 엔티티를 거친다 — id 를 보존할 수 없는 테이블. */
        JAVA,
        /** 다른 경로가 복사한다 (context fork). */
        ELSEWHERE,
        /** 복사하지 않는다. */
        NONE
    }

    /**
     * @param extraWhere {@code SQL} 정책에서 원본 행을 걸러내는 추가 조건. 없으면 null.
     */
    public record Entry(Class<?> entity, Policy policy, String reason, String extraWhere) {
        static Entry sql(Class<?> entity) {
            return new Entry(entity, Policy.SQL, null, null);
        }
        static Entry sql(Class<?> entity, String extraWhere) {
            return new Entry(entity, Policy.SQL, null, extraWhere);
        }
        static Entry of(Class<?> entity, Policy policy, String reason) {
            return new Entry(entity, policy, reason, null);
        }
    }

    /**
     * SQL 복사의 실행 순서이기도 하다. id 정합에는 순서가 필요 없지만 FK 를 켠 배포에서는
     * 부모가 먼저 들어가야 한다 — semantic table → semantic column.
     */
    public static final List<Entry> ENTRIES = List.of(
            Entry.sql(SemanticTable.class),
            Entry.sql(SemanticColumn.class),
            Entry.sql(SemanticAccessRule.class),
            // 식별자는 name 이라 모든 행이 복사 대상이다. expr 은 text_store 에 있어 별도로 옮긴다(copyTextRows).
            Entry.sql(SemanticExpression.class),
            Entry.sql(SemanticJoin.class),

            Entry.of(RetrievalConfig.class, Policy.JAVA,
                    "PK 가 (config_id) 단일이라 id 를 보존할 수 없다. 자연키가 (domain, config_key) 라"
                            + " 재발급이 무해하고 가리키는 자식도 없다."),

            Entry.of(PromptMain.class, Policy.ELSEWHERE, "copyContextToVersion"),
            Entry.of(ToolMain.class, Policy.ELSEWHERE, "copyContextToVersion"),
            Entry.of(ResponseFormatMain.class, Policy.ELSEWHERE, "copyContextToVersion"),
            Entry.of(AgentCustomContext.class, Policy.ELSEWHERE, "copyContextToVersion"),
            Entry.of(NodeConfig.class, Policy.ELSEWHERE, "copyContextToVersion"),
            Entry.of(CodeMapping.class, Policy.ELSEWHERE,
                    "copyContextToVersion — 행이 새 id 를 받고 수기 값(quvi_code_value)이 그 id 를 따라간다."
                            + " 수집 값은 version 밖이라 옮기지 않는다."),
            Entry.of(DocumentQuery.class, Policy.ELSEWHERE,
                    "copyContextToVersion — 행이 새 id 를 받고 문장 본문(text_store)이 그 id 를 따라간다. ref 가 짝을 잇는다."),
            Entry.of(DocumentEntry.class, Policy.ELSEWHERE,
                    "copyContextToVersion — 쓴 항목은 문서(version 밖)를 document_id 로 가리킨다."),
            Entry.of(DecodingRule.class, Policy.ELSEWHERE,
                    "copyContextToVersion — 행이 새 id 를 받고 설정(quvi_decoding_rule_param)이 그 id 를 따라간다."
                            + " 규칙이 쓰는 Column Profile 은 version 밖이라 옮기지 않는다."),
            Entry.of(DecisionExampleVersion.class, Policy.ELSEWHERE,
                    "copyContextToVersion — id 목록만 복사하고 예제 본문(quvi_decision_example)은 복사하지 않는다. 본문은 Universe 에 한 번만 있다."),
            // 행 id 를 보존할 수 없다(PK 가 단일 id) — 사본은 새 id 를 받고 case_key 가 짝을 잇는다.
            Entry.of(EvalCase.class, Policy.ELSEWHERE, "copyContextToVersion"),

            Entry.of(LayerVersion.class, Policy.NONE,
                    "version 축 자신이다. 복사의 대상이 아니라 복사가 만드는 것."),
            Entry.of(PrSelectedEntry.class, Policy.NONE,
                    "그 PR 이 무엇을 골랐나의 기록이다. 새 version 으로 따라가면 사람이 하지 않은 선택이 생긴다."),
            Entry.of(SlPrReview.class, Policy.NONE,
                    "그 PR 을 누가 승인했나의 기록이다. 새 version 으로 따라가면 아무도 하지 않은 승인이 생긴다."),
            Entry.of(QuviBotBranchPointer.class, Policy.NONE,
                    "사람이 그 Universe 에서 마지막에 고른 Branch 를 가리키는 포인터다. 새 version 으로 따라가면 고르지 않은 Branch 를 가리킨다."),
            Entry.of(McpBranchPointer.class, Policy.NONE,
                    "사람이 그 Universe 에서 MCP 채널로 마지막에 쓰던 Branch 를 가리키는 포인터다. 새 version 으로 따라가면 쓰지 않은 Branch 를 가리킨다."),
            Entry.of(AnswerBranchPointer.class, Policy.NONE,
                    "사람의 답을 agent 가 마지막으로 고친 Branch 를 가리키는 포인터다. 새 version 으로 따라가면 고치지 않은 Branch 를 가리킨다."),
            Entry.of(QuviBotSessionState.class, Policy.NONE,
                    "agent session 하나가 튜닝 중인 Branch 를 가리키는 포인터다. 새 version 으로 따라가면 그 session 이 열지 않은 Branch 를 가리킨다."),
            Entry.of(SlBranchWriter.class, Policy.NONE,
                    "그 branch 에 누가 썼나의 기록이다. 새 version 으로 따라가면 쓰지 않은 사람이 제안자에 든다."),
            Entry.of(DecisionTrainingRun.class, Policy.NONE,
                    "Universe 의 실행 기록 — version_id 는 prompt 를 읽은 Version 을 가리킬 뿐 그 Version 의 정의가 아니다"),
            Entry.of(EvalRun.class, Policy.NONE,
                    "어느 version 에서 돌았나의 실행 이력이다. 복사하면 돌지 않은 실행이 생긴다.")
    );
}
