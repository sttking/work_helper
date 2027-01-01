package com.daquv.quvi.service.audit;


import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.regex.Pattern;

/**
 * Audit Log 한 줄의 Action 을 사람이 거르고 세는 갈래로 묶은 것 — 읽을 때 유도하고 저장하지 않는다.
 *
 * <p>invariant: 화면의 분류({@link #of})와 DB 의 거르기·세기({@link #RULES} 의 LIKE 패턴)가 같은 규칙 표
 * 하나를 읽는다. 둘이 따로 살면 "승인" 으로 걸렀는데 "편집" 으로 보이는 줄이 생긴다.
 *
 * <p>invariant: 둘 다 대소문자를 가리지 않는다 — DB 쪽은 {@link #lower} 로 낮춘 패턴을 {@code LOWER(열)} 에 건다. LIKE 는
 * DB 의 collation 따라 가리기도(PostgreSQL·Oracle) 안 가리기도(MySQL·MSSQL 기본) 해서, 한쪽만 가리면 같은 줄이 DB 마다
 * 다른 갈래로 걸린다.
 *
 * <p>invariant: 규칙은 <b>위에서부터 처음 맞는 것</b>이 이긴다. {@code …/pr/merge} 는 {@code …/merge}
 * 에도 맞으므로 순서가 곧 판정이다.
 */
public enum AuditActionKind {
    EDIT,
    /** 답하던 agent 가 낸 Suggestion 과 운영자의 그 처리 — 편집이 아니다, 반영은 사람이 한다. */
    SUGGEST,
    PR_OPEN,
    PR_CANCEL,
    /** Semantic Layer Maintainer 가 남의 PR 을 merge 하지 않고 닫은 것. */
    PR_DECLINE,
    APPROVE,
    REQUEST_CHANGES,
    REVIEW,
    MERGE,
    REVERT,
    BRANCH,
    GOVERNANCE,
    ROLE,
    /** ExecuteSql 이 받은 읽기 전용이 아닌 문장 — 거절·물음·거절한 답·실행 모두. 고객 DB 를 바꾸는 것이라 조회가 아니다. */
    WRITE,
    /** login 과 logout. */
    LOGIN,
    /** 대화가 들고 있지 않은 조회 — 운영자의 Semantic Layer 정의 열람, MCP 로 붙은 agent 의 조회 tool. */
    READ,
    OTHER;

    /**
     * {@code summaryLike} 가 있으면 요청 요약도 맞아야 한다 — 같은 경로에 판정만 본문으로 갈리는 조작이 있다
     * (Pull Request 검토의 승인·변경 요청, 설정 카드의 영역). 요약이 없는 줄은 그 규칙에 맞지 않는다.
     */
    public record Rule(String actionLike, String summaryLike, AuditActionKind kind, Pattern actionRegex,
                       Pattern summaryRegex) {

        private Rule(String actionLike, String summaryLike, AuditActionKind kind) {
            this(actionLike, summaryLike, kind, toRegex(actionLike),
                    summaryLike == null ? null : toRegex(summaryLike));
        }

        private Rule(String actionLike, AuditActionKind kind) {
            this(actionLike, null, kind);
        }

        boolean matches(String action, String summary) {
            if (!actionRegex.matcher(action).matches()) {
                return false;
            }
            return summaryRegex == null || (summary != null && summaryRegex.matcher(summary).matches());
        }
    }

    private static final String SL = "POST /semantic-layer/";

    private static final String VERSIONS = SL + "versions/%";

    /** 어느 규칙에도 맞지 않으면 {@link #OTHER} 다. */
    public static final List<Rule> RULES = List.of(
            new Rule("login", LOGIN),
            new Rule("logout", LOGIN),
            new Rule(AuditLogService.ACTION_WRITE, WRITE),
            // 조회 — 공통 입구가 남기는 정의 열람(GET)과 MCP 표면이 남기는 조회 tool. 대화가 든 조회는 애초에 이 표에 없다.
            new Rule("GET %", READ),
            new Rule("tool.Get%", READ),
            new Rule("tool.List%", READ),
            // 동사가 Get·List 가 아닌 조회 tool — 이름은 dispatcher 가 남기는 wire 이름이다.
            new Rule("tool.ExecuteSql", READ),
            new Rule("tool.Skill", READ),
            new Rule("tool.AskUserQuestion", READ),
            new Rule("tool.RetrieveCodeMapping", READ),
            new Rule("tool.ReadFile", READ),
            new Rule("tool.ReadIssues", READ),
            new Rule("tool.ReadVersions", READ),
            // 설정 화면의 읽기 — 옛 GetSettings 는 위의 tool.Get% 가 맡는다.
            new Rule("tool.ReadResources", READ),
            new Rule("tool.ReadQuFeed", READ),
            new Rule("tool.ReadPipelines", READ),
            new Rule("tool.ReadProspector", READ),
            new Rule("tool.ReadStarterQuestions", READ),
            new Rule("tool.ReadUniverses", READ),
            new Rule("tool.ReadAuditLog", READ),
            new Rule("tool.ReadInquiryPurposes", READ),
            new Rule("tool.ReadTraining", READ),
            new Rule("tool.ReadEval", READ),
            // 옛 이름(ReadAgentTest)으로 남은 줄 — Audit Log 는 덧붙이기만 하므로 옛 이름의 규칙을 새 이름 곁에 둔다.
            new Rule("tool.ReadAgentTest", READ),
            // 표를 고르지 않은 source db 는 Physical Table 목록을 읽을 뿐이다 — 핸들러가 요약에 남기는 표지로 들이기와 가른다.
            new Rule("tool.ImportTables", "%listing=physicalTables%", READ),
            new Rule("tool.ImportTables", "%preview=importTables%", READ),
            new Rule("tool.SearchWeb", READ),
            new Rule("tool.LookAtCanvas", READ),
            // 데이터 표면의 맡긴 질문과 그 답으로 쓴 카드 — 밖의 agent 가 부른 것만 이 표에 온다.
            new Rule("tool.AskData", READ),
            new Rule("tool.MakeDataResponse", READ),
            // 데이터 표면의 조회 tool 가운데 동사가 Get·List 가 아닌 것 — Data Endpoint 호출.
            new Rule("tool.CallDataEndpoint", READ),
            new Rule("tool.ReadDataEndpoint", READ),
            // 데이터 표면의 Audit Log 내려받기 — 주소를 받는 호출과 그 주소를 읽는 줄(stage=read) 모두 읽기다.
            new Rule("tool.ExportAuditLog", READ),
            // 데이터 표면의 화면 도구 가운데 조회 — 표면이 조회로 치는 목록(McpScreenToolCatalog.reads)과 같다.
            new Rule("tool.ShapedSql", READ),
            new Rule("tool.ShapedColumns", READ),
            new Rule("tool.TablePreview", READ),
            new Rule("tool.RunSavedSql", READ),
            new Rule("tool.ExportQuery", READ),
            new Rule("tool.ExportAnswerItem", READ),
            new Rule("tool.MarkMyVocSeen", READ),
            new Rule("tool.ReadMyReport", READ),
            new Rule("tool.ReadReportFileFormats", READ),
            new Rule("tool.PlanReportPptx", READ),
            new Rule("tool.ExportReportPptx", READ),
            new Rule("tool.ExportReportHtml", READ),
            new Rule("tool.ReadNotificationResponse", READ),
            new Rule("tool.PreviewPipeline", READ),
            // 걷힌 화면 도구가 남긴 조회 줄 — SuggestSavedSqlTitle 은 아래 Suggest% 보다 앞서야 Suggestion 으로 읽히지 않는다.
            new Rule("tool.ColumnStats", READ),
            new Rule("tool.ExportTable", READ),
            new Rule("tool.SuggestSavedSqlTitle", READ),
            // 데이터 표면에서 Semantic Layer 구성요소의 주소를 읽은 줄 — 읽지 못한 줄도 같은 행동 이름이고 요약이 주소로 시작한다.
            new Rule("resource.read", "uri=quvi-data://%", READ),
            // POST 로 도는 읽기 — 미리보기·SQL 의 manifest·가져오기 화면의 소스 짝 제안. Semantic Layer 를 바꾸지 않는다.
            // 이름 모양으로 읽기를 가르지 못하므로 새 조회는 여기에 경로를 적는다 — 적지 않으면 아래 SL 규칙이 편집으로 읽는다.
            new Rule(SL + "%preview", OTHER),
            // 걷힌 Retrieval 미리보기가 남긴 행 — 지우면 옛 읽기가 아래 retrieval 규칙에 걸려 편집으로 읽힌다.
            new Rule(SL + "%search-test", OTHER),
            new Rule(SL + "manifest-for-sql", OTHER),
            new Rule(SL + "import-sources", OTHER),
            // Semantic Layer 밖에서 POST 로 도는 읽기 — 거른 Eval Case 반출, IdP 역할 매핑 미리보기. 아래 Eval Case·역할 규칙보다 앞서야 한다.
            new Rule("POST /api/eval/sql/eval-cases/export", OTHER),
            new Rule("POST /api/test/sql/test-cases/export", OTHER),
            new Rule("POST /roles/idp-mappings/preview", OTHER),
            // 판정은 본문에 있다. 본문이 잘려 판정을 못 읽은 검토는 "검토" 로 남는다.
            new Rule(VERSIONS + "/reviews", "%\"verdict\":\"APPROVED\"%", APPROVE),
            new Rule(VERSIONS + "/reviews", "%\"verdict\":\"CHANGES%", REQUEST_CHANGES),
            new Rule(VERSIONS + "/reviews", REVIEW),
            new Rule(VERSIONS + "/pr/merge", MERGE),
            new Rule(VERSIONS + "/pr/partial-merge", MERGE),
            new Rule(VERSIONS + "/pr/delete", PR_CANCEL),
            new Rule(VERSIONS + "/pr/decline", PR_DECLINE),
            new Rule(VERSIONS + "/pr", PR_OPEN),
            new Rule(VERSIONS + "/merge", MERGE),
            new Rule(VERSIONS + "/partial-merge", MERGE),
            new Rule(VERSIONS + "/revert", REVERT),
            // 검색 가중치는 version 경로 아래 있지만 Branch 작업이 아니라 Semantic Layer 설정이다.
            new Rule(VERSIONS + "/retrieval/%", EDIT),
            // 화면의 Branch 포인터 밀기는 Branch 작업이 아니다 — 공통 입구가 받아들인 것은 남기지 않고, 막힌 시도와 그 전에 남은 줄만 온다.
            new Rule(SL + "versions/active-branch/touch", OTHER),
            new Rule(SL + "versions%", BRANCH),
            new Rule("tool.CreateBranch", BRANCH),
            // 방치 규칙이 닫은 줄 — 사람이 닫은 것(위 versions 경로)과 같은 Branch 작업이다.
            new Rule(AuditLogService.ACTION_BRANCH_CLOSE, BRANCH),
            new Rule(AuditLogService.ACTION_BRANCH_CREATE, BRANCH),
            new Rule(AuditLogService.ACTION_BRANCH_SWITCH, BRANCH),
            new Rule(SL + "%", EDIT),
            // version 축의 그 밖의 편집 — Eval Case · node 배선 · context(화면).
            new Rule("POST /api/eval/sql/eval-cases%", EDIT),
            new Rule("POST /api/test/sql/test-cases%", EDIT),
            // 카드로 한 Eval Case 반입 — 화면에서는 위 eval-cases 경로의 쓰기다. EditEval 의 다른 op 와 이름이 같아 요약의 op 로 가른다.
            new Rule("tool.EditEval", "%op=import%", EDIT),
            new Rule("tool.RunTest", "%op=import%", EDIT),
            new Rule("POST /agent-nodes/%", EDIT),
            // 옛 경로 — 이 이름을 바꾸기 전의 줄은 고쳐 쓰지 않으므로(append-only) 읽을 때 같은 갈래로 센다.
            new Rule("POST /pipeline-nodes/%", EDIT),
            new Rule("POST /my/custom-context/commits/%/revert", REVERT),
            // Semantic Layer Version 밖의 되돌리기 — Document 항목, Resources Version·Users Version, MCP 서버의 지난 판, Pipeline stream.
            // 그 화면의 다른 쓰기가 무슨 갈래이든 되돌리기는 되돌리기다. 계정 복구(/users/{id}/restore)는 지난 모습으로 돌리는 것이 아니다.
            new Rule("POST /document/entries/%/revert", REVERT),
            new Rule("POST /resources-versions/%/restore", REVERT),
            new Rule("POST /users-versions/%/restore", REVERT),
            new Rule("POST /mcp-servers/%/versions/%/restore", REVERT),
            new Rule("POST /pipelines/%/streams/%/revert", REVERT),
            // 같은 되돌리기를 tool 로 한 줄 — 위 화면 경로와 같은 갈래다.
            new Rule("tool.EditDocument", "%revert=true%", REVERT),
            new Rule("tool.EditPipelines", "%op=revert%", REVERT),
            new Rule("POST /my/custom-context%", EDIT),
            new Rule("POST /context/%", EDIT),
            // console slash /context 는 걷혔지만 그것이 남긴 행은 남는다 — 지우면 옛 편집이 필터에서 빠진다.
            new Rule("slash.context.%", EDIT),
            // 걷힌 /note 표면이 남긴 행 — 교정안 승인은 승인, 닫기는 검토, 되돌리기는 되돌리기. POST 로 도는 읽기·자동 측정은 편집이 아니다.
            new Rule("POST /note/reviews/%/approve", APPROVE),
            new Rule("POST /note/reviews/%/resolve", REVIEW),
            new Rule("POST /note/commits/%/revert", REVERT),
            new Rule("POST /note/search-test", OTHER),
            new Rule("POST /note/document-queries/%/assay", OTHER),
            new Rule("POST /note/%", EDIT),
            // agent 가 tool 로 한 편집 — 이름은 seed tools.yaml 의 Semantic Layer 편집 묶음이다.
            new Rule("tool.AddExpression", EDIT),
            new Rule("tool.EditExpression", EDIT),
            new Rule("tool.DeleteExpression", EDIT),
            new Rule("tool.EditColumn", EDIT),
            new Rule("tool.EditTable", EDIT),
            new Rule("tool.AddJoin", EDIT),
            new Rule("tool.EditJoin", EDIT),
            new Rule("tool.DeleteJoin", EDIT),
            new Rule("tool.SetColumnVisibility", EDIT),
            new Rule("tool.DeleteTable", EDIT),
            new Rule("tool.DeleteColumn", EDIT),
            new Rule("tool.EditColumnLabel", EDIT),
            new Rule("tool.AddContext", EDIT),
            // 자기 context 를 이전 모습으로 되돌린 카드 — Context 화면의 도구가 영역(myContext)을 받은 뒤의 줄이다.
            new Rule("tool.EditContext", "%area=myContext%restoreTo=%", REVERT),
            new Rule("tool.EditContext", "%restoreTo=%area=myContext%", REVERT),
            new Rule("tool.EditContext", EDIT),
            new Rule("tool.DeleteContext", EDIT),
            // 설정 카드로 한 Version 복원·기록 되돌리기 — 화면의 /resources-versions/·/users-versions/ 아래 restore 와 같은 되돌리기다.
            // 영역이 무엇이든 되돌리기라 아래 영역 규칙(Semantic Table Owner·역할 …)보다 앞에 둔다.
            new Rule("tool.EditSettings", "%op=restore%", REVERT),
            new Rule("tool.EditResources", "%op=restore%", REVERT),
            new Rule("tool.EditSettings", "%op=revert%", REVERT),
            new Rule("tool.EditResources", "%op=revert%", REVERT),
            // 설정 카드로 바꾼 node 배선·context — 화면에서는 위 /agent-nodes/·/context/·/my/custom-context 와 Semantic Context
            // 탭(/semantic-layer/ 아래)의 쓰기다. 카드의 [적용] 은 tool 줄로 남아 영역이 요약에만 있다.
            new Rule("tool.EditSettings", "%area=agentNodes%", EDIT),
            new Rule("tool.EditResources", "%area=agentNodes%", EDIT),
            new Rule("tool.EditSettings", "%area=agentTags%", EDIT),
            new Rule("tool.EditResources", "%area=agentTags%", EDIT),
            // 옛 area 이름 — 이름을 바꾸기 전의 줄은 고쳐 쓰지 않으므로 읽을 때 같은 갈래로 센다.
            new Rule("tool.EditSettings", "%area=pipelineNodes%", EDIT),
            new Rule("tool.EditResources", "%area=pipelineNodes%", EDIT),
            new Rule("tool.EditSettings", "%area=pipelineTags%", EDIT),
            new Rule("tool.EditResources", "%area=pipelineTags%", EDIT),
            new Rule("tool.EditSettings", "%area=toolTuning%", EDIT),
            new Rule("tool.EditResources", "%area=toolTuning%", EDIT),
            new Rule("tool.EditSettings", "%area=customContext%", EDIT),
            new Rule("tool.EditResources", "%area=customContext%", EDIT),
            new Rule("tool.EditSettings", "%area=semanticContext%", EDIT),
            new Rule("tool.EditResources", "%area=semanticContext%", EDIT),
            // 내 context 의 스냅샷 복원은 화면의 /my/custom-context/commits/{id}/revert 와 같은 되돌리기다 — 아래 편집 규칙보다 앞에 둔다.
            // 누름은 카드의 인자 순서(area 가 앞)지만 agent 의 첫 호출은 순서가 정해지지 않아 둘 다 둔다.
            new Rule("tool.EditSettings", "%area=myContext%restoreTo=%", REVERT),
            new Rule("tool.EditResources", "%area=myContext%restoreTo=%", REVERT),
            new Rule("tool.EditSettings", "%restoreTo=%area=myContext%", REVERT),
            new Rule("tool.EditResources", "%restoreTo=%area=myContext%", REVERT),
            new Rule("tool.EditSettings", "%area=myContext%", EDIT),
            new Rule("tool.EditResources", "%area=myContext%", EDIT),
            new Rule("tool.EditSettings", "%area=personalContext%", EDIT),
            new Rule("tool.EditResources", "%area=personalContext%", EDIT),
            // 콘솔 agent 만 쓰는 Code Mapping·Decoding Rule·Decision Training — 그 화면은 /semantic-layer/ 아래라 화면의 쓰기는
            // 위 SL 규칙이 편집으로 읽는다. 여기 없으면 같은 편집이 사람이 했느냐 agent 가 했느냐에 따라 "그 밖" 으로 갈린다.
            // 값 고치기·지금 수집·JSON 가져오기도 화면에서는 /semantic-layer/ 아래의 쓰기다.
            new Rule("tool.EditCodeMappings", EDIT),
            // EditCodeMappings 의 옛 이름 — 이미 남은 줄을 읽는다.
            new Rule("tool.AddCodeMapping", EDIT),
            new Rule("tool.EditCodeMapping", EDIT),
            new Rule("tool.DeleteCodeMapping", EDIT),
            new Rule("tool.AddCodeValues", EDIT),
            new Rule("tool.DeleteCodeValues", EDIT),
            // 확인 카드로 누르는 Semantic Layer 화면의 버튼도 같다 — Drift 탭의 저장(옛 줄의 Run now·무시도)은 /semantic-layer/drift/
            // 아래의 쓰기다. Drift 탭은 설정 카드의 영역이라 요약의 영역으로 가른다.
            new Rule("tool.EditSettings", "%area=driftWatch%", EDIT),
            new Rule("tool.EditResources", "%area=driftWatch%", EDIT),
            // Physical Table 을 들이는 것 — 화면의 POST /semantic-layer/import·import/ddl 과 같은 갈래다.
            new Rule("tool.ImportTables", EDIT),
            new Rule("tool.EditDecodingRules", EDIT),
            // EditDecodingRules 의 옛 이름 — 이미 남은 줄을 읽는다.
            new Rule("tool.AddDecodingRule", EDIT),
            new Rule("tool.EditDecodingRule", EDIT),
            new Rule("tool.DeleteDecodingRule", EDIT),
            new Rule("tool.EditTraining", EDIT),
            // EditTraining 의 옛 이름 — 이미 남은 줄을 읽는다.
            new Rule("tool.ImportTrainingExamples", EDIT),
            new Rule("tool.SampleTrainingExamples", EDIT),
            new Rule("tool.EditTrainingExamples", EDIT),
            new Rule("tool.PickTrainingExampleAnswers", EDIT),
            new Rule("tool.StartTrainingRun", EDIT),
            new Rule("tool.ApplyTrainingRun", EDIT),
            new Rule("tool.SetDecisionMethod", EDIT),
            new Rule("tool.DeleteDecisionHead", EDIT),
            // Suggestion — 내는 쪽(Suggest*), 판정 카드를 세우는 쪽(Review*), 카드를 누른 사람의 판정이 한 갈래다.
            new Rule("tool.Suggest%", SUGGEST),
            new Rule("tool.ReviewSuggestion", SUGGEST),
            new Rule("POST /suggestions/%", SUGGEST),
            // 은퇴한 도구·경로 — 그 전에 쌓인 줄을 읽을 때만 맞는다. 이름은 이미 쓰인 행을 가르려고만 남겼고 seed tools.yaml 에는 없다.
            new Rule("tool.ReviewGoldCandidate", SUGGEST),
            new Rule("tool.AddAnalysisContext", EDIT),
            new Rule("tool.EditAnalysisContext", EDIT),
            new Rule("tool.DeleteAnalysisContext", EDIT),
            new Rule("tool.WriteNote", EDIT),
            new Rule("tool.EditNote", EDIT),
            new Rule("tool.DeleteNote", EDIT),
            new Rule("tool.WriteClip", EDIT),
            new Rule("tool.EditClip", EDIT),
            new Rule("tool.DeleteClip", EDIT),
            new Rule("tool.WriteOrigin", EDIT),
            new Rule("tool.DeleteOrigin", EDIT),
            new Rule("POST /gold-digger/suggestions/%", SUGGEST),
            new Rule("POST /universes/%/table-owners", GOVERNANCE),
            // 설정 카드로 바꾼 Semantic Table Owner — 화면의 위 경로와 같은 갈래다.
            new Rule("tool.EditSettings", "%area=tableOwners%", GOVERNANCE),
            new Rule("tool.EditResources", "%area=tableOwners%", GOVERNANCE),
            // 은퇴한 경로 — 그 전에 쌓인 줄을 읽을 때만 맞는다.
            new Rule("POST /universes/%/model-owners", GOVERNANCE),
            // 승인이 필요한 동작의 틀 — Approval Rule 저장, 신청·결정·바깥 결정·Permit 사용의 줄(approval.*), 신청·결정 요청. Custom Role 은 역할이다.
            new Rule("POST /universes/%/approval-rules%", GOVERNANCE),
            // 설정 카드로 바꾼 Approval Rule·Custom Role — 화면의 위 경로와 같은 갈래다.
            new Rule("tool.EditSettings", "%area=approvalRules%", GOVERNANCE),
            new Rule("tool.EditResources", "%area=approvalRules%", GOVERNANCE),
            new Rule("tool.EditSettings", "%area=customRoles%", ROLE),
            new Rule("tool.EditResources", "%area=customRoles%", ROLE),
            new Rule("POST /chat/release-request%", GOVERNANCE),
            new Rule("approval.%", GOVERNANCE),
            new Rule("POST /custom-roles%", ROLE),
            new Rule("POST /users/%/roles", ROLE),
            new Rule("POST /roles/%", ROLE),
            new Rule("role.idp-sync", ROLE),
            // 설정 카드로 바꾼 역할 — 계정의 운영자가 준 역할(Users 화면의 /users/{id}/roles)과 IdP 역할 매핑(/roles/idp-mappings).
            // 카드의 [적용] 은 tool 줄로 남아 영역이 요약에만 있다. 누름은 카드의 인자 순서(area 가 앞)지만 agent 의 첫 호출은 순서가
            // 정해지지 않아 둘 다 둔다.
            new Rule("tool.EditSettings", "%area=users %roles=%", ROLE),
            new Rule("tool.EditResources", "%area=users %roles=%", ROLE),
            new Rule("tool.EditSettings", "%roles=%area=users%", ROLE),
            new Rule("tool.EditResources", "%roles=%area=users%", ROLE),
            new Rule("tool.EditSettings", "%area=roles%", ROLE),
            new Rule("tool.EditResources", "%area=roles%", ROLE),
            // Guard Rule 추가·고치기·지우기 — 고객 DB 로 가는 SQL 을 막는 규칙을 바꾼다. 저장하지 않는 판정(/rules/try)은 바꾼 것이 아니다.
            new Rule("POST /query-guard/rules/try", OTHER),
            new Rule("POST /query-guard/rules", EDIT),
            new Rule("POST /query-guard/rules/%", EDIT),
            // 같은 것을 설정 카드로 한 줄 — 이 op 이름은 영역 queryGuard 에만 있다. 같은 영역의 시험 실측·Bench 적재 따위는 그 밖이다.
            new Rule("tool.EditSettings", "%op=addRule%", EDIT),
            new Rule("tool.EditResources", "%op=addRule%", EDIT),
            new Rule("tool.EditSettings", "%op=updateRule%", EDIT),
            new Rule("tool.EditResources", "%op=updateRule%", EDIT),
            new Rule("tool.EditSettings", "%op=deleteRule%", EDIT),
            new Rule("tool.EditResources", "%op=deleteRule%", EDIT),
            // 스케줄러가 남기는 Query Guard cycle — 바꾼 것이 아니다. 앞 이름(yaja)으로 쌓인 줄도 같은 갈래로 읽힌다.
            new Rule(AuditLogService.ACTION_QUERY_GUARD_CYCLE + "%", OTHER),
            new Rule("yaja.cycle.%", OTHER));

    /**
     * 무엇을 바꾼 갈래인가 — 로그인·조회·그 밖의 조작이 아닌 것. Audit Log 화면이 처음 여는 범위(바뀐 것·막힌 것)는
     * 이 갈래의 줄과 막힌 줄이다. 조회와 로그인은 화면을 여는 것만으로 쌓여 변경을 첫 쪽에서 밀어낸다.
     */
    public boolean isChange() {
        return this != LOGIN && this != READ && this != OTHER;
    }

    public static AuditActionKind of(String action, String summary) {
        if (action == null) {
            return OTHER;
        }
        for (Rule rule : RULES) {
            if (rule.matches(action, summary)) {
                return rule.kind();
            }
        }
        return OTHER;
    }

    /** DB 의 {@code LOWER(열) LIKE} 에 bind 할 패턴. */
    public static String lower(String likePattern) {
        return likePattern.toLowerCase(Locale.ROOT);
    }

    // 패턴에 `_` 를 쓰지 않는다 — LIKE 에서 한 글자 와일드카드라 정규식과 뜻이 갈린다.
    private static Pattern toRegex(String likePattern) {
        if (likePattern.indexOf('_') >= 0) {
            throw new IllegalArgumentException("LIKE 패턴에 '_' 를 쓰지 않는다: " + likePattern);
        }
        StringJoiner regex = new StringJoiner(".*");
        for (String part : likePattern.split("%", -1)) {
            regex.add(Pattern.quote(part));
        }
        return Pattern.compile(regex.toString(), Pattern.DOTALL | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
