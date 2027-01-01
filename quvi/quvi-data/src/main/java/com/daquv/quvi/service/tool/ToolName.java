package com.daquv.quvi.service.tool;

import com.daquv.quvi.config.bootstrap.SeedManifest;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 내장(native) 도구 이름의 단일 name-contract.
 *
 * <p>이 enum 은 *이름 목록*일 뿐 *도구 정의(description·parameters)의 출처가 아니다* — 정의의 정본은 seed
 * manifest 이고 기동이 배포 행에 맞춘다. 여기서 고정하는 건 핸들러↔등록 사이의 이름 계약뿐이다.</p>
 *
 * <p>강제는 두 시점으로 분할된다:</p>
 * <ul>
 *   <li><b>(b)등록 ≡ (c)핸들러 = 컴파일타임</b>: factory 의 조건부 등록 판정({@link #linkedIn})과
 *       handler 의 name match({@link #matches})가 모두 같은 멤버를 참조 → 이름 오타는 컴파일 에러.</li>
 *   <li><b>(a)정의 = 기동 맞추기 뒤</b>: {@code NativeToolContractValidator} 가 이 집합 ↔ ACTIVE
 *       {@code quvi_tool} / seed manifest 를 대조하고, 어긋나면 ERROR 로 남는다.</li>
 * </ul>
 *
 *
 * <p><b>이름 모양</b>: PascalCase, 목록을 돌려주는 도구는 복수형(ListTables·ListContexts). 강제하는
 * 검사는 없다 — 어기면 이름이 갈릴 뿐 아무것도 안 깨지므로, 새 블록을 쓸 때 여기를 보고 맞춘다.
 * 이름을 바꾸면 옛 이름은 여기가 아니라 seed manifest 의 {@code formerNames} 에 적는다 — 기동이 배포 행의 이름과
 * node 배선을 새 이름으로 옮긴다. 대소문자만 바꾼 이름은 그것도 필요 없다({@link #matches} 가 case-insensitive).</p>
 */
public enum ToolName {

    // ── nl2sql (SQL agent) ──
    // 사람에게 묻고 그 자리에서 turn 을 끝낸다 — 질의 agent·orchestrator·운영자 agent 가 같은 도구를 쓴다. 답은 사람의 다음 발화로 온다.
    // 옛 ReQuestion(문장 하나)을 잇는다 — 선택지 없이 열린 질문도 된다. 옛 이름은 seed manifest 의 formerNames 에 있다.
    ASK_USER_QUESTION("AskUserQuestion"),
    // 쓰지 않는다 — 운영자 agent 의 Semantic Layer·context 편집 도구마다 하나씩 선 Suggest 도구. 인자는 그 도구와 같고
    // 호출 한 건이 Suggestion 으로 남는다. 짝은 AgentSuggestionService.SUGGEST_TOOLS 가 든다.
    SUGGEST_ADD_EXPRESSION("SuggestAddExpression"),
    SUGGEST_EDIT_EXPRESSION("SuggestEditExpression"),
    SUGGEST_DELETE_EXPRESSION("SuggestDeleteExpression"),
    SUGGEST_EDIT_COLUMN("SuggestEditColumn"),
    SUGGEST_EDIT_TABLE("SuggestEditTable"),
    SUGGEST_ADD_JOIN("SuggestAddJoin"),
    SUGGEST_EDIT_JOIN("SuggestEditJoin"),
    SUGGEST_DELETE_JOIN("SuggestDeleteJoin"),
    SUGGEST_ADD_CONTEXT("SuggestAddContext"),
    SUGGEST_EDIT_CONTEXT("SuggestEditContext"),
    SUGGEST_DELETE_CONTEXT("SuggestDeleteContext"),
    // SL 상세 조회 — 질의 agent 와 운영자 agent 가 공유한다.
    GET_TABLE_SCHEMA("GetTableSchema"),
    EXECUTE_SQL("ExecuteSql"),
    RETRIEVE_CODE_MAPPING("RetrieveCodeMapping"),

    // ── orchestrator (대화 turn 의 맨 위) ──
    // AskData 는 /mcp/data 표면의 같은 이름 도구와 하는 일이 같다 — 거기서는 밖의 agent 가, 여기서는 orchestrator 가 부른다.

    // ── quvibot (admin orchestrator) ──
    // custom skill 의 본문을 싣는 도구 — 도구가 많은 node 에서도 늘 Resident 다(ToolDeferral).
    // 동사가 없는 이유: 목록은 이미 system prompt 의 카탈로그에 있어 조회 동사가 설 자리가 없다.
    // 옛 이름 LoadSkill 은 seed manifest 의 formerNames 에 있다 — 기동이 배포 행을 이 이름으로 옮길 뿐, 옛 이름으로 불리면 받지 않는다.
    SKILL("Skill"),
    ADD_EXPRESSION("AddExpression"),
    EDIT_EXPRESSION("EditExpression"),
    DELETE_EXPRESSION("DeleteExpression"),
    EDIT_COLUMN("EditColumn"),
    // column 의 질의 표면 노출(INCLUDED⇄EXCLUDED) 일괄 전환 — EditColumn(설명, 단건)과 갈라 둔 이유는
    // 설명은 컬럼별 값이고 노출 여부는 집합에 거는 값이라 한 도구에 섞으면 계약이 흐려지기 때문이다.
    SET_COLUMN_VISIBILITY("SetColumnVisibility"),
    // import-from-db 가 DEPRECATED 로 둔 semantic column 의 정리 — 그 밖의 column 은 질의 표면에서 내리는 것(SetColumnVisibility)이다.
    DELETE_COLUMN("DeleteColumn"),
    EDIT_TABLE("EditTable"),
    DELETE_TABLE("DeleteTable"),
    // 결과 열 이름(Column Label). 읽기·쓰기 모두 Semantic Layer label 과 Column Label 저장소를 한 도구에서 다룬다 —
    // 운영자가 하려는 일은 "이 열 이름" 하나이고, 어느 저장 위치인지는 해소 순서가 정한다.
    LIST_COLUMN_LABELS("ListColumnLabels"),
    EDIT_COLUMN_LABEL("EditColumnLabel"),
    // Semantic Layer 화면의 Document 탭 — 읽기는 Document 항목(drift 와 함께)과, view 로 Document Query·시험 실행. 쓰기는 항목을
    // Branch 에 쓰고, op 로 Document Query 의 등록·수정·거두기·지금 Index 카드를 세운다(사람이 책임지는 쓰기, DOC-C8).
    LIST_DOCUMENTS("ListDocuments"),
    EDIT_DOCUMENT("EditDocument"),
    ADD_JOIN("AddJoin"),
    EDIT_JOIN("EditJoin"),
    DELETE_JOIN("DeleteJoin"),
    // Physical Table 을 Semantic Table 로 들이는 것 — source(db·ddl)마다 카드를 세울 뿐이고, 표를 고르지 않은 db 는 Physical Table
    // 목록을 읽는다. Semantic Layer 파일의 들이기·내보내기는 고를 것이 없는 화면의 일이라 도구가 아니다.
    IMPORT_TABLES("ImportTables"),
    // Table 축이 canonical — 편집 도구(EditTable)와 어휘를 맞춘다. SL 의 "model" 은 물리 테이블 1:1
    // 이라 봇이 별개 개념으로 오해했다.
    // 상세 조회는 여기 없다 — GET_TABLE_SCHEMA 를 질의 agent 와 공유한다.
    LIST_TABLES("ListTables"),
    EDIT_EVAL("EditEval"),
    GET_LOG("GetLog"),
    GET_WORKFLOW_TRACE("GetWorkflowTrace"),
    // GetWorkflowTrace 의 앞 단계 — workflowId 를 손에 쥐기 전에 발화를 추리는 목록.
    LIST_WORKFLOWS("ListWorkflows"),
    // Audit Log 화면과 같은 컨트롤러로 읽는다 — 누가 읽고 어느 줄이 보이는지가 화면과 한 판정이다.
    READ_AUDIT_LOG("ReadAuditLog"),
    // 조회 목적의 기록 — 고른 기록과 그 아래 조회, 선언 없이 받은 조회. 설정은 Settings 화면의 것이라 읽지도 쓰지도 않는다.
    READ_INQUIRY_PURPOSES("ReadInquiryPurposes"),
    // Eval 화면의 읽기 하나(view) — 케이스별 판정과 Eval Run 목록. 옛 이름 ReadAgentTest 는 seed manifest 의 formerNames 에
    // 있고, 밖의 MCP client 가 부르는 옛 이름은 운영자 표면이 이 이름으로 받는다(McpServerToolService#currentName).
    READ_EVAL("ReadEval"),
    // 쓰지 않는다 — Eval Case 를 만들고 고치고 지우자는 Suggestion. 쓰기는 사람이 카드(콘솔)나 화면(MCP 가이드)에서 한다.
    // 답하는 agent 도 ADD 를 쓴다 — 거기서는 같은 모양의 Suggestion 이 큐에 남는다.
    SUGGEST_ADD_EVAL_CASE("SuggestAddEvalCase"),
    SUGGEST_EDIT_EVAL_CASE("SuggestEditEvalCase"),
    SUGGEST_DELETE_EVAL_CASE("SuggestDeleteEvalCase"),
    // Prospector 가 turn 하나에 대해 남기는 비정상 조회 Detection — 이유 코드와 점수만 받는다. 본문 칸이 없다.
    REPORT_ANOMALY("ReportAnomaly"),
    // 답하는 agent 가 남긴 Suggestion 의 큐 — 읽고, 하나씩 판정 카드로 세운다. 닫는 것은 카드를 누른 사람이다.
    LIST_SUGGESTIONS("ListSuggestions"),
    REVIEW_SUGGESTION("ReviewSuggestion"),
    // Issue — 누가 언제까지 무엇을 고치는지. 읽기 하나, 쓰기 하나(op)다. 만들기·고치기·Question 의 답·VOC 신고자에게 가는 답은
    // 카드를 세울 뿐이고 사람이 눌러 Issue 화면·Inbox 와 같은 길로 쓴다. 댓글과 Question(kind QUESTION 의 create)은 바로 쓴다.
    READ_ISSUES("ReadIssues"),
    EDIT_ISSUES("EditIssues"),
    // 끝난 분석 답변을 분석가가 본 기록 — 카드를 세울 뿐이고 사람이 눌러야 turn 에 남는다.
    SUBMIT_ANALYSIS_REVIEW("SubmitAnalysisReview"),
    // Branch 와 Pull Request — main 위의 대화는 agent 가 이름 지은 Branch 를 열고서야 쓴다(카드 없이, 사람 없는 turn 에서도). Version 의
    // 나머지 수명(EditVersions 의 op — 옮겨 서기·PR 열기·거두기·판정·닫기·merge·Branch 닫기·다시 열기·rebase·되돌리기·지우기)은
    // 카드를 세울 뿐이고 사람이 눌러 버전 화면과 같은 길로 쓴다.
    CREATE_BRANCH("CreateBranch"),
    READ_VERSIONS("ReadVersions"),
    EDIT_VERSIONS("EditVersions"),
    // Decision Training 화면 — 읽기 하나(view), 쓰기 하나(op). head·Training Run·Training Example 을 읽고, Training Example 은
    // Branch 에 쓴다. 답을 고르는 것과 head 를 두고 고르고 지우는 것은 사람의 몫이라(DN-I3·DN-I10) 카드를 세울 뿐이다. 예제를 들이는
    // op 는 출처를 받을 뿐 판정 입력·답을 받지 않는다. 다른 종류의 training 도 view·op 로 더한다.
    READ_TRAINING("ReadTraining"),
    EDIT_TRAINING("EditTraining"),
    // Decoding Rule 화면 — 읽기 하나(view), 쓰기 하나(op). 규칙은 target column 으로 가리키고(별도 id 를 모델에게 주지 않는다) Branch
    // 에 바로 쓴다. Column Profile 의 값은 ListDecodingRules 의 view, 지금 수집은 EditDecodingRules 의 op 다 — 수집은 고객 DB 에 나가
    // 카드를 세울 뿐이다.
    LIST_DECODING_RULES("ListDecodingRules"),
    EDIT_DECODING_RULES("EditDecodingRules"),
    // Universes 화면 — 읽기 하나(view), 쓰기 하나(op). 읽기는 화면과 같은 컨트롤러로 한다. 조립·이름·배정·Assignment Condition·해체
    // op 는 카드를 세울 뿐이고, 사람이 눌러 화면과 같은 길로 쓴다 — 누가 어느 데이터에 서는지와 되돌릴 수 없는 해체는 사람의 몫이다.
    READ_UNIVERSES("ReadUniverses"),
    EDIT_UNIVERSES("EditUniverses"),
    // 설정 화면 — 사이드바 묶음 하나에 읽기 하나와 카드 하나(SettingBundle). 영역 하나가 화면 하나이고 바꾸는 것은 카드를 누른
    // 사람이다. 화면의 시험 버튼(op test)은 저장하는 것이 없어 카드 없이 부르는 사람으로 곧바로 돈다. Pipelines 는 데이터 작업이라
    // 묶음과 따로 제 한 쌍이다.
    READ_RESOURCES("ReadResources"),
    EDIT_RESOURCES("EditResources"),
    READ_QU_FEED("ReadQuFeed"),
    EDIT_QU_FEED("EditQuFeed"),
    READ_PIPELINES("ReadPipelines"),
    EDIT_PIPELINES("EditPipelines"),
    // Prospector·Starter Questions 화면 — Context 묶음의 화면이지만 닿는 도구가 없어 화면마다 제 한 쌍이다.
    READ_PROSPECTOR("ReadProspector"),
    EDIT_PROSPECTOR("EditProspector"),
    READ_STARTER_QUESTIONS("ReadStarterQuestions"),
    EDIT_STARTER_QUESTIONS("EditStarterQuestions"),
    // Code Mappings 화면 — 이름과 값의 읽기는 RetrieveCodeMapping 이고, mapping 은 columnHint 로 가리킨다. 수집 기록은 읽기 하나,
    // 정의·직접 입력 값·지금 수집·JSON 가져오기·폴더는 쓰기 하나(op)다. 지금 수집과 가져오기는 카드를 세울 뿐이라 사람이 눌러 화면과
    // 같은 길로 쓴다.
    LIST_CODE_MAPPING_RUNS("ListCodeMappingRuns"),
    EDIT_CODE_MAPPINGS("EditCodeMappings"),
    LIST_CONTEXTS("ListContexts"),
    GET_CONTEXT("GetContext"),
    EDIT_CONTEXT("EditContext"),
    ADD_CONTEXT("AddContext"),
    DELETE_CONTEXT("DeleteContext"),
    // session 작업 공간 — 올린 파일과 agent 가 만든 파일. MCP 표면에는 없다(그 channel 에는 파일이 없다).
    // Bash 는 프로세스를 띄우지 않는 quvi 안의 셸이라 작업 공간 밖에 닿지 않는다 — 쓰기는 outputs/ 뿐이다.
    BASH("Bash"),
    // 셸이 만들지 못하는 파일 — xlsx·docx·pptx, 양식 채우기, .html 에 끼우는 Data Endpoint.
    WRITE_FILE("WriteFile");

    private final String wire;

    ToolName(String wire) {
        this.wire = wire;
    }

    /** LLM 에 노출되는 canonical 이름 (seed manifest / DB 의 tool_name 과 일치). */
    public String wire() {
        return wire;
    }

    /** handler {@code canHandle} 용 — case-insensitive. */
    public boolean matches(String toolName) {
        return wire.equalsIgnoreCase(toolName);
    }

    /** 표기만 다른 이름도 같은 멤버로 — 내장 tool 이 아니면(MCP tool 등) empty. */
    public static Optional<ToolName> of(String toolName) {
        return Arrays.stream(values()).filter(t -> t.matches(toolName)).findFirst();
    }

    /** factory 조건부 등록 판정용 — pipeline link 된 이름 집합에 있으면 등록. */
    public boolean linkedIn(Set<String> allowedToolNames) {
        if (allowedToolNames == null || allowedToolNames.isEmpty()) {
            return false;
        }
        for (String name : allowedToolNames) {
            if (matches(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 관측된/선언된 도구 이름을 대조용 key 로 접는다 — 표기 차이와 seed manifest 의 옛 이름({@code formerNames})을
     * 흡수한다. 등록 밖 이름(MCP 도구·폐기된 이름)은 표기만 접어서 돌려준다.
     *
     * <p>핸들러 match 가 case-insensitive 이므로({@link #matches}) 모델이 어떤 표기로 불러도 도구는
     * 정상 실행된다. 그 이름을 문자열 정확 일치로 대조하는 쪽은 실행과 어긋나 <b>조용히</b> 빗나가므로
     * (eval 도구 한도가 그렇게 통과해 버렸다) 대조는 이 key 로 한다.
     */
    public static String canonicalKey(String toolName) {
        if (toolName == null) {
            return null;
        }
        String trimmed = toolName.trim();
        // 실행은 지금 이름만 받지만, 사람이 적어 둔 대조 값(테스트의 도구별 한도 등)은 옛 이름 그대로 남아 있다.
        String current = FormerEvalToolNames.current(trimmed);
        return FormerNames.MAP.getOrDefault(current, current).toLowerCase(Locale.ROOT);
    }

    private static final class FormerNames {
        static final Map<String, String> MAP = SeedManifest.readSeededFormerNames();
    }

    /** 모든 멤버의 canonical 이름 (기동 정합성 검사 · seed 대조용). */
    public static Set<String> canonicalNames() {
        return Arrays.stream(values())
                .map(ToolName::wire)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
