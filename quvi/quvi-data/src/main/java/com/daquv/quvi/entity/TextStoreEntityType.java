package com.daquv.quvi.entity;

public enum TextStoreEntityType {
    PROMPT_MAIN,
    GRAPH_COLUMN,
    // semantic table 의 source comment — import-from-db 가 본 DB comment 원문. entityId = "{versionId}:{tableId}",
    // fieldName = "sourceComments". semantic table 의 description 은 행 컬럼이라 이 타입에 다른 필드는 없다. 옛 "unverified" 칸은
    // 행의 컬럼으로 옮겨 갔고 UnverifiedColumnMigration 만 읽는다.
    GRAPH_TABLE,
    // Expression 의 본문. entityId = "{versionId}:{expressionId}", fieldName = "expr". 옛 "referenceable" 칸은 행의 컬럼으로
    // 옮겨 갔고 ExpressionReferenceableColumnMigration 만 읽는다.
    EXPRESSION,
    // Join 의 본문. entityId = "{versionId}:{joinId}", fieldName = "expr". JOIN = 4자.
    JOIN,
    // 옛 "evalProfile"·"starterDraw" 칸은 quvi_eval_case 의 컬럼으로 옮겨 갔고 EvalCaseOwnedColumnsMigration 만 읽는다. 옛
    // "turn0OutcomeType"·"turn0GoldSourceId" 칸도 컬럼으로 옮겨 갔고 EvalCaseTurn0ColumnsMigration 이 옮기고 지운다.
    EVAL_CASE,
    SQL_BOOKMARK,
    // 실행 조건("eval_settings") — 모델 이름·Eval Profile 이름 목록처럼 길이가 정해지지 않은 값이 들어 있어 행의 칸에 두지 않는다.
    // 옛 "settingsVersion"·"settingsOrigin" 칸은 quvi_eval_run 의 컬럼으로 옮겨 갔고 EvalRunSettingsVersionColumnMigration·
    // EvalRunStartedOnColumnsMigration 이 옮기고 지운다.
    EVAL_RUN,
    // 옛 "eval_profile"·"maskDisplayRequired" 칸은 quvi_eval_run_result 의 컬럼으로 옮겨 갔고
    // EvalRunResultOwnedColumnsMigration 만 읽는다. 옛 "matched_gold" 칸의 번호는 컬럼으로, 이유는 "matched_gold_reason" 으로
    // 옮겨 갔고 EvalRunResultMatchedGoldMigration 이 옮기고 지운다.
    EVAL_RUN_RESULT,
    // 실행된 Trajectory 한 걸음의 호출 인자. entityId = "{resultId}:{turnIndex}:{seq}" (합성 키 —
    // 행 쪽 PK 가 복합이라 surrogate id 가 없다). entity_type VARCHAR(30) 제약 안이어야 함 —
    // EVAL_RUN_RESULT_TOOL_CALL_STEP = 정확히 30자라 이보다 긴 이름은 못 쓴다.
    EVAL_RUN_RESULT_TOOL_CALL_STEP,
    /**
     * Eval Profile — Eval 가 Eval Case 를 돌릴 때 실행한 사람의 것 대신 싣는 Request Attribute 한 벌. entityId =
     * universeId, fieldName = Profile 이름(30자 이내), 본문은 {@code {"attributes":{"이름":"값" | ["값",…]}}} JSON.
     * Profile 마다 행이 따로라 두 사람이 다른 Profile 을 함께 고쳐도 서로 덮지 않는다. 해체가 이 칸을 같이 지운다.
     * 걷어낼 때 enum 한 줄과 EvalProfileService 만 지운다. EVAL_PROFILE = 12자.
     */
    EVAL_PROFILE,
    /**
     * 걷은 종류 — 값은 quvi_universe_source.mask_policy_fallback_name 컬럼으로 옮겼다.
     * 남은 행은 기동 변환(TextStoreOwnedColumnsMigration)만 읽고, 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다.
     * 옛 칸: entityId = universeSourceId, fieldName = "name". Universe 해체가 binding 과 함께 지운다. MASK_POLICY_FALLBACK = 20자.
     */
    MASK_POLICY_FALLBACK,
    /**
     * 걷은 종류 — 값은 quvi_universe_config.masking_exception 컬럼으로 옮겼다. 남은 행은 기동 변환(SettingColumnsMigration)만
     * 읽고, 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다. 컬럼보다 길어 옮기지 못한 칸은 남고 Universe 해체가 함께
     * 지운다. 옛 칸: entityId = universeId, fieldName = "body". MASKING_EXCEPTION = 17자.
     */
    MASKING_EXCEPTION,
    // Training Example 의 판정 입력(field "input", 봉인). entityId = example id. 옛 field "served"(운영 중 head 가 고른 것)는
    // quvi_decision_example 의 served_* 컬럼으로 옮겼다 — 남은 칸은 기동 변환(DecisionServedColumnsMigration)만 읽는다.
    // DECISION_EXAMPLE = 16자.
    DECISION_EXAMPLE,
    // Training Run 의 평가 결과(field "result"). entityId = run id. 가중치는 숫자 행(quvi_decision_head_param)이다. 옛 field
    // "semanticFingerprint" 는 quvi_decision_training_run.semantic_fingerprint 컬럼으로 옮겼다 — 남은 칸은 기동 변환
    // (DecisionRunFingerprintColumnMigration)만 읽는다. DECISION_RUN = 12자.
    DECISION_RUN,
    // 배포가 더한 Linear Probe Probe Template의 messages(field "messages", JSON 배열, 값 없이 자리표시만). entityId = Probe Template id.
    // LINEAR_PROBE_EXAMPLE = 20자 — Probe Template이 되기 전 이름이라 저장 값으로 남긴다.
    LINEAR_PROBE_EXAMPLE,
    // Linear Probe 의 Training Run 이 학습한 가중치(field "probe"). entityId = run id. 옛 평가 칸("result")은
    // quvi_linear_probe_run.evaluation 컬럼으로 옮겨 갔고 LinearProbeRunEvaluationColumnMigration 만 읽고 지운다.
    // LINEAR_PROBE_RUN = 16자.
    LINEAR_PROBE_RUN,
    // 옛 "toolChoice" 칸은 quvi_generation 의 컬럼으로 옮겨 갔고 GenerationInputColumnsMigration 만 읽고 지운다.
    GENERATION,
    NODE,
    // 옛 "resumeCount"·"resumedAt"·"userStopped"·"retractedAt"·"retractedKeepsQuestion"·"answerIssueId"·
    // "answerBranchVersionId"·"answerWroteToBranch"·"analysisIntent"·"starterRating"·"entry" 칸은 quvi_workflow 의 컬럼으로 옮겨
    // 갔고 WorkflowResumeColumnsMigration·WorkflowUserStoppedColumnMigration·WorkflowRetractionColumnsMigration·
    // WorkflowAnswerColumnsMigration·WorkflowAnalysisIntentColumnMigration·WorkflowStarterRatingColumnMigration·
    // WorkflowStartedByAskDataColumnMigration 만 읽는다. 옛 "reportMade"·"reportDataRef"·"decidedColumnLabelsIndex" 칸도 quvi_workflow 의
    // 컬럼으로 옮겨 갔고 WorkflowOwnedColumnsMigration 만 읽고 지운다. 옛 "failure"·"askDataRecord"·"signals" 칸도
    // quvi_workflow 의 컬럼으로 옮겨 갔고 WorkflowRecordColumnsMigration 만 읽고 지운다.
    // Support Call 의 옛 "supportOf"·"supportCall:…" 칸은 quvi_support_call_link 표로 옮겨 갔고 SupportCallLinkTableMigration 만 읽는다.
    WORKFLOW,
    // 옛 "channel" 칸은 quvi_session 의 컬럼으로 옮겨 갔고 SessionChannelColumnMigration 만 읽는다. 옛 "conversationTrigger" 칸도
    // quvi_session 의 컬럼으로 옮겨 갔다. "triggerTurn" 은 맡아 둔 Trigger turn 의 본문이고, 아직 남기지 않았다는 표시는
    // quvi_session.trigger_turn_held 컬럼이다. 옛 두 칸은 SessionTriggerValuesMigration 만 읽는다.
    SESSION,
    // 옛 "mcp:<userId>:<universeId>"·"quvibot:<userId>:<universeId>" 칸(Branch 포인터)은 quvi_mcp_branch_pointer·
    // quvi_quvibot_branch_pointer 표로 옮겨 갔고 McpBranchPointerTableMigration·QuviBotBranchPointerTableMigration 과 계정 삭제만 읽는다.
    // session 의 짧은 값("activeBranch"·"agentBranch"·"startedBy"·"evalRunCount")은 quvi_quvibot_session_state 의 행으로, chat 대화의
    // "planTurn" 은 quvi_session 의 컬럼으로 옮겨 갔고 QuviBotSessionStateTableMigration·SessionTriggerValuesMigration 만 읽는다.
    // 화면 기록의 옛 조각 목록 "transcriptSegments" 는 그 행의 조각 수로 옮겨 갔고 QuviBotTranscriptSegmentsColumnMigration 만 읽는다.
    QUVIBOT_SESSION,
    QUVIBOT_SESSION_INDEX,
    // 에이전트가 저장했다는 표시는 quvi_custom_report.agent_saved·agent_trigger_id 에, 지정 공유의 받는 사람은 quvi_report_share_target 에
    // 산다 — 옛 칸("savedByAgent"·"sharedWith")은 ReportAgentSaveAndShareTablesMigration 이 옮긴다.
    CUSTOM_REPORT,
    // 스냅샷이 바뀐 시각과 권한 셰이핑 고지는 quvi_custom_report.snapshot_written_at·access_notices 에 산다 — 옛 칸("_written"·"_notices")은
    // ReportSnapshotWrittenColumnMigration·ReportAccessNoticesColumnMigration 이 옮긴다.
    CUSTOM_REPORT_DATA,
    // 초안의 소유자·쓰기 시각은 quvi_report_draft 에 산다 — 옛 칸("_owner"·"_written")은 ReportSlotTablesMigration 이 옮긴다.
    CUSTOM_REPORT_DATA_DRAFT,
    // Universe 에 공유된 보고서를 남이 열었을 때, 그 사람 권한으로 다시 조회한 행.
    // entityId = "{reportId}:{userId}" (합성 키 — 한 보고서가 보는 사람 수만큼 칸을 갖는다). 칸의 등록(문장 지문·쓰기 시각·권한 셰이핑
    // 고지)은 quvi_report_viewer_slot 에 산다 — 옛 칸("_src"·"_written")은 ReportSlotTablesMigration 이, "_notices" 는
    // ReportAccessNoticesColumnMigration 이 옮긴다.
    // entity_type VARCHAR(30) 제약 안이어야 함 — CUSTOM_REPORT_DATA_VIEWER = 25자.
    CUSTOM_REPORT_DATA_VIEWER,
    // 보고서 화면이 값을 넣어 다시 읽은 dataset 하나의 행 — 그 값으로 돈 사람의 칸이다. entityId =
    // "{reportId}:{userId}:{idx}" 또는 초안이면 "d{draftId}:{userId}:{idx}". 칸의 등록(지문)은 quvi_report_value_slot 에 산다 —
    // 옛 칸("_src")은 ReportSlotTablesMigration 이 옮기고 "_written" 은 새 자리 없이 지운다. CUSTOM_REPORT_DATA_VALUES = 25자.
    CUSTOM_REPORT_DATA_VALUES,
    // 힙 한도를 넘은 dataset 의 행 — 위 셋의 ds:{idx}:meta 가 rowsRef 로 가리킨다. entityId 는
    // "{소유 칸}:{token}" 이고 실행 중 아직 소유가 없을 때는 "S:{token}" 이다. fieldName = "row:{n}".
    // 거둘 칸의 표시는 quvi_report_rows_mark 에 산다 — 옛 표시 칸("T:{ref}", "mark")은 ReportRowsMarkTableMigration 이 옮긴다.
    // CUSTOM_REPORT_DATA_ROWS = 23자.
    CUSTOM_REPORT_DATA_ROWS,
    // Data Endpoint 의 질문(field "question"). entityId = endpointId. 나머지 값은 그 endpoint 의 Saved SQL 행
    // (quvi_sql_bookmark)에 있다 — 옛 짧은 칸과 소유자 색인 칸("owner:{userId}")은 DataEndpointColumnsMigration 만,
    // 옛 도구 설명 칸("toolDescription")은 DataEndpointToolMigration 만 읽는다. REPORT_MCP_QUERY = 16자.
    REPORT_MCP_QUERY,
    // 옛 봉인 표시 칸("sealed"·"sealedUsers"·"sealedOperators")은 quvi_nl2sql_result 의 컬럼으로 옮겨 갔고
    // Nl2sqlResultOwnedColumnsMigration 이 읽고 지운다 — 다 옮기기 전에는 봉인을 읽는 쪽도 함께 본다.
    NL2SQL_RESULT,
    // Query Guard 주기 실행 기록(quvi_query_guard_run)의 긴 글 — fieldName = "error_message"·"metrics_json". 옛 이름
    // YAJA_PIPELINE_RUN 의 칸은 QueryGuardRunTextStoreKindMigration 이 옮긴다. QUERY_GUARD_RUN = 15자.
    QUERY_GUARD_RUN,
    // 물리 SQL 은 상태와 무관하게 한 곳에 한 번만 저장한다 — 상태별로 본문을 나눠 들면 전이마다
    // 복사·삭제가 생긴다. entity_type 컬럼이 VARCHAR(30) 제약이라 30자 이내여야 함.
    YAJA_SQL,
    // 등록된 규칙(표현·전략)의 본문. fieldName = "body". 개인 소유의 옛 "agentTypes"·"nodes" 칸은 행의 컬럼으로 옮겨 갔고
    // CustomContextPlacementColumnsMigration 만 읽는다. universe 소유의 옛 "agentTypes" 칸은 CustomContextScopeMigration 만 읽는다.
    AGENT_CUSTOM_CONTEXT,
    // 개인 소유 custom context 의 커밋 — 사람 하나에 한 칸. entityId = userId, fieldName = "log"(커밋 목록 JSON)
    // 와 "snap:{커밋 id}"(그 시점 전체 JSON). 쓰는 것은 quring 이다.
    // CUSTOM_CONTEXT_COMMIT = 21자.
    CUSTOM_CONTEXT_COMMIT,
    // 보고서의 Report Version. entityId = reportId, fieldName = "log"(목록 JSON) 와, 칸 본문마다 entityId =
    // "{reportId}:{본문 sha256}", fieldName = "body"(그 본문 — 보고서 안에서 한 벌). 여기 두는 이유는 ReportVersionService 에.
    // CUSTOM_REPORT_VERSION = 21자.
    CUSTOM_REPORT_VERSION,
    /**
     * 옛 Universe 단위 agentTypes — entityId = universeId. 기동이 {@link #CONTEXT_SCOPE_VERSION} 으로 옮긴다.
     * seed 맞추기의 옛 지문 "seedBootStamp" 는 quvi_universe.seed_boot_stamp 로 옮겨 갔고 SeedBootStampColumnMigration 만 지운다.
     * 지난 배포가 남긴 custom context node 채우기의 끝 표시 "customContextNodesFilled" 는 그 보정이
     * quvi_startup_correction 으로 옮기며 지운다. Universe 해체가 함께 지운다. CONTEXT_SCOPE = 13자.
     */
    CONTEXT_SCOPE,
    /**
     * prompt·response format·custom context 의 agentTypes 와 custom context 가 실릴 node — version 에 하나,
     * 이름 키. entityId = versionId, fieldName = 종류, 본문은 {@code {"이름":["NL2SQL","BOT"]}} JSON.
     * CONTEXT_SCOPE_VERSION = 21자.
     */
    CONTEXT_SCOPE_VERSION,
    /** Document Query 의 SQL 본문. entityId = 문장 id, fieldName = "sql". DOCUMENT_QUERY = 14자. */
    DOCUMENT_QUERY,
    // 배포 공지 목록(field "items")과 공지 그룹 목록("groups") — 배포 전체에 하나라 entityId 는 고정값이다. 목록이 되기 전의
    // 한 칸("body")은 AnnouncementItemsMigration 만 읽는다. ANNOUNCEMENT = 12자.
    ANNOUNCEMENT,
    // 테이블 비고 — DB Source·스키마 하나에 한 칸, 본문은 {"테이블명":"비고"} JSON. entityId =
    // "{connectionId}:{schema}". binding 이 아니라 연결로 거는 이유는 TableRemarkService 에. TABLE_REMARK = 12자.
    TABLE_REMARK,
    // 보고서 목록의 폴더 — 사람 하나에 한 칸. entityId = userId, fieldName = "body", 본문은
    // {"folders":[{"id","name"}],"assign":{"reportId":"folderId"}} JSON. 폴더가 왜 사람마다인지는
    // ReportFolderService 에. REPORT_FOLDER = 13자.
    REPORT_FOLDER,
    /**
     * 운영 목록·Saved SQL 목록의 폴더 — 폴더를 가진 쪽(entityId)마다 한 entity, 목록마다 한 field. entityId =
     * "universe:{universeId}" · "deployment" · "person:{userId}", fieldName = 목록 이름. 본문은
     * {@code {"folders":[{"id","name"}],"assign":{"itemId":"folderId"}}} JSON. Universe 해체와 계정 삭제가 자기 entity 를 지운다.
     * 걷어낼 때 enum 한 줄과 listfolder 패키지만 지운다. LIST_FOLDER = 11자.
     */
    LIST_FOLDER,
    /**
     * 걷은 종류 — 속성 이름 매핑은 quvi_universe_config.attribute_mapping(배포 행) 컬럼으로 옮겼다. 남은 행은 기동
     * 변환(SettingColumnsMigration)만 읽고, 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다. 옛 칸: entityId =
     * "GLOBAL", fieldName = "body". ATTRIBUTE_MAPPING = 17자.
     */
    ATTRIBUTE_MAPPING,
    /**
     * 걷은 종류 — 값은 quvi_universe_config.assignment_condition 컬럼으로 옮겼다.
     * 남은 행은 기동 변환(TextStoreOwnedColumnsMigration)만 읽고, 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다.
     * 옛 칸: entityId = universeId, fieldName = "condition". Universe 해체가 함께 지운다. UNIVERSE_ASSIGNMENT = 19자.
     */
    UNIVERSE_ASSIGNMENT,
    /**
     * 걷은 종류 — 규칙(방치 일수)은 quvi_universe_config.branch_auto_close_days, 마지막 정리 시각은
     * quvi_universe_config.branch_last_swept_at 컬럼으로 옮겼다. 옛 규칙 칸(entityId = universeId, fieldName = "body",
     * {@code {"idleDays":30}})은 기동 변환(TextStoreOwnedColumnsMigration)만 읽고 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다. 옛 시각 칸
     * (fieldName = "lastSweptAt")은 아무도 읽지 않는다. Universe 해체가 함께 지운다. BRANCH_AUTO_CLOSE = 17자.
     */
    BRANCH_AUTO_CLOSE,
    /**
     * 걷은 종류 — 값은 quvi_db_connections.execute_as_* 컬럼으로 옮겼다.
     * 남은 행은 기동 변환(TextStoreOwnedColumnsMigration)만 읽고, 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다.
     * 옛 칸: entityId = connectionId, fieldName = "executeAs", 본문은 {@code {"enabled","roleTemplate","lowercase"}} JSON.
     * DB_CONNECTION = 13자.
     */
    DB_CONNECTION,
    /**
     * 모델별 토큰 보정(글자/토큰 비율·창·정확 세기 가능 여부) — 배포 전체에 한 벌이라 entityId 는 고정값이다.
     * fieldName = "body", 본문은 {@code {"modelType|url|modelName": {...}}} JSON. 이 서버는 모델을 부르지 않아 읽는
     * 쪽이 없다 — 이미 저장된 행을 읽을 수 있게 값만 남는다. 걷어낼 때 enum 한 줄을 지운다. LLM_TOKEN_CALIBRATION = 21자.
     */
    LLM_TOKEN_CALIBRATION,
    /**
     * 원격 MCP Server 의 MCP Server Version(server.json·연결 칸·승인) — 서버 하나에 한 칸. entityId = 서버 id,
     * fieldName = "log", 본문은 MCP Server Version 목록 JSON. 여기 두는 이유는 McpServerVersionService 에.
     * Webhook 이면 fieldName = "secrets" 에 비밀 헤더 값이 헤더 이름별 암호문 JSON 으로 함께 산다(WebhookSecretStore).
     * MCP_SERVER_VERSION = 18자.
     */
    MCP_SERVER_VERSION,
    /**
     * Suggestion — 대화에서 정해진 조직 지식의 초안과 그 판정. entityId = "{universeId}:{workflowId}", fieldName =
     * 출처({@code Suggestion.Source}), 본문은 후보 목록 JSON. 목록이 있는 turn 은 quvi_suggestion_turn 행이 들고, 큐는 그 표로
     * 찾는다. 옛 큐 도장 칸(entityId = universeId, "QUEUE_STAMP")은 SuggestionTurnTableMigration 만 읽는다. 반영 중 표시는 quvi_lease
     * 이고, 남은 옛 표시 칸("{출처}_APPLYING_{번호}")은 SuggestionApplyingMarkPurge 가 지운다. SUGGESTION = 10자.
     */
    SUGGESTION,
    /**
     * Expression Linking 의 Eval Case 가져오기에서 LLM 이 판단한 「Gold SQL 이 계산한 Expression」. entityId =
     * "{universeId}:{입력 지문}"(지문 = 판단 prompt·모델·Gold SQL·후보 목록 — {@code ExpressionGoldUseJudge}), fieldName =
     * "used", 본문은 이름 목록 JSON. 입력이 같으면 다시 묻지 않고, 하나라도 바뀌면 다른 칸이라 낡은 판단이 쓰일 일이 없다 — Version 에
     * 매이지 않아 Branch 와 main 이 같은 입력이면 함께 쓴다. 해체가 Universe 접두로 지운다. EXPR_GOLD_USE = 13자.
     */
    EXPR_GOLD_USE,
    /**
     * 걷은 종류 — Prospector 의 Universe 기본값은 quvi_universe_config.prospector_enabled·prospector_settings 컬럼으로, Universe 마다
     * 훑은 자리는 quvi_universe_config.prospector_cursor_at 컬럼으로, 사람마다 읽은 자리는 quvi_prospector_watermark 표로, Universe Admin 이 자기
     * turn 에 채운 항목은 quvi_user.prospector_overlay 컬럼으로 옮겼다 — 옛 칸({@code "{universeId}"}, fieldName = "default"·"cursor" /
     * {@code "{universeId}:{userId}"}, fieldName = "watermark" / {@code "u:{userId}"}, fieldName = "overlay")은 기동
     * 변환(ProspectorSettingColumnsMigration·ReadCursorColumnsMigration·ProspectorWatermarkTableMigration·
     * ProspectorOverlayColumnMigration)만 읽는다. 남은 Universe 의 칸은 해체가, 사람의 칸은 계정 삭제가 지운다. PROSPECTOR = 10자.
     */
    PROSPECTOR,
    /**
     * 질문에 받은 답을 agent 가 고쳐 온 Branch 는 quvi_answer_branch_pointer 표로 옮겼다 — 옛 칸(entityId
     * {@code "{universeId}:{userId}"}, fieldName = "branch")은 기동 변환(AnswerBranchPointerTableMigration)만 읽는다. 이름이
     * SURVEY 인 것은 Survey 가 따로 돌던 때 생긴 칸이라서다 — 바꾸면 아직 남은 옛 칸이 끊긴다. 그때 쓰던 {@code "{universeId}"}
     * 칸(설정·coverage)은 아무도 읽지 않고, 해체가 지운다. SURVEY = 6자.
     */
    SURVEY,
    /**
     * Tool Policy — 배포 전체에 한 벌이라 entityId 는 고정값이다. fieldName = "body", 본문은
     * {@code {"defaultAllow":true,"tools":{"이름":{...}}}} JSON. 걷어낼 때 enum 한 줄과 ToolPolicyService 만 지운다.
     * TOOL_POLICY = 11자.
     */
    TOOL_POLICY,
    /**
     * MCP Guardrail 정책 — 배포 전체에 한 벌이라 entityId 는 고정값이다. fieldName = "body", 본문은
     * {@code {"mode":"MONITOR","rules":{"규칙 id":{...}}}} JSON. 걷어낼 때 enum 한 줄과 GuardrailPolicyService 만 지운다.
     * GUARDRAIL = 9자.
     */
    GUARDRAIL,
    /**
     * 걷은 종류 — 값은 quvi_layer_version.settings 컬럼으로 옮겼다. 남은 행은 기동 변환(VersionSettingColumnMigration)만 읽고,
     * 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다. 컬럼보다 길어 옮기지 못한 칸은 남고 version 삭제가 함께 지운다.
     * 옛 칸: entityId = versionId, fieldName = "body", 본문은 정한 항목만 담은 JSON. VERSION_SETTING = 15자.
     */
    VERSION_SETTING,
    /**
     * Branch 에서만 사는 tool 설명·응답 문구 덮어쓰기(Tool Tuning) — version 하나에 한 칸. entityId = versionId,
     * fieldName = "body", 본문은 {@code {"descriptions":{"도구":"…"},"responses":[{…}]}} JSON. main 으로는 merge 되지
     * 않는다. 걷어낼 때 enum 한 줄과 ToolTuningService 만 지운다. VERSION_TOOL_TUNING = 19자.
     */
    VERSION_TOOL_TUNING,
    /**
     * 옛 배포가 쓴 Semantic Layer branch 의 쓴 사람 칸 — 지금은 quvi_sl_branch_writer 가 받고, 남은 칸은
     * SlBranchWriterTableMigration 만 읽어 그 table 로 옮기고 지운다. entityId = {@code "{versionId}:{userId}"},
     * fieldName = "body". 걷어낼 때 enum 한 줄과 SlBranchWriterTableMigration 만 지운다. SL_BRANCH_WRITER = 16자.
     */
    SL_BRANCH_WRITER,
    /**
     * Code Mapping 수집 한 벌의 최근 수집 기록 — 수집 행에는 마지막 한 번만 남아서, 자동 수집이 언제 돌았고 언제 실패했는지가
     * 안 보인다. entityId = 수집 한 벌 id, fieldName = "log", 본문은 최근 것부터 {@code [{at,by,status,count,message}]} JSON.
     * 걷어낼 때 enum 한 줄과 CodeCollectionLog 만 지운다. CODE_COLLECTION_LOG = 19자.
     */
    CODE_COLLECTION_LOG,
    /**
     * Resources Version — 배포에 사슬 하나. entityId = {@code e-<시각>-<임의>}(한 건), fieldName = "body". 항목마다 마지막 건을
     * 가리키는 표시는 quvi_version_item_latest 표로 옮겼다 — 옛 칸(entityId = {@code i-<항목 키 sha256>})은 기동
     * 변환(VersionItemLatestTableMigration)만 읽는다. RESOURCES_VERSION = 17자.
     */
    RESOURCES_VERSION,
    /** Users Version — {@link #RESOURCES_VERSION} 과 같은 모양의 사슬. USERS_VERSION = 13자. */
    USERS_VERSION,
    /**
     * 칸에 들지 않는 Instance Message 본문 — entityId = 받는 process 의 boot id, fieldName = message id. 행은
     * {@code quvi_instance_message} 에 있고 여기는 본문뿐이다. 받는 쪽이 꺼낼 때, 받는 process 가 죽어 거둘 때 지운다.
     * INSTANCE_MESSAGE = 16자.
     */
    INSTANCE_MESSAGE,
    /**
     * 걷은 종류 — MCP 정방향 서버의 서명 키는 이제 quvi_deployment_secret 에 있다. 남은 행은 DeploymentSecrets 가 처음 읽을 때
     * 그 table 로 옮기고 지운다. 지원하는 가장 오래된 release line 이 이 옮기기를 실으면 걷는다. 옛 칸: entityId = {@code deployment}, fieldName = {@code signingKey}.
     * MCP_OAUTH_KEY = 13자.
     */
    MCP_OAUTH_KEY,
    /**
     * 걷은 종류 — 2차 인증 복구 코드를 해시하는 키와 그 옛 키들은 이제 quvi_deployment_secret 에 있다. 남은 행은
     * DeploymentSecrets 가 처음 읽을 때 그 table 로 옮기고 지운다. 지원하는 가장 오래된 release line 이 이 옮기기를 실으면 걷는다. 옛 칸: entityId = {@code deployment},
     * fieldName = {@code key} · {@code legacyKeys}. RECOVERY_CODE_KEY = 17자.
     */
    RECOVERY_CODE_KEY,
    /**
     * MCP client 에 내준 권한 하나(사람 × client)의 본문 — 만든 뒤 바뀌지 않는다. 살아 있는지와 지금 refresh id 는
     * quvi_mcp_oauth_grant 의 행이 진다. entityId = {@code {userId}:{grantId}} (사람을 지울 때 앞부분으로 함께 지운다),
     * fieldName = {@code grant}, 본문은 JSON. 그 table 이 생기기 전의 본문은 refresh id 를 품고 있어, McpOAuthGrantStore 가
     * 처음 읽을 때 그 id 로 행을 세운다 — 본문의 id 는 지우지 않고 남지만, 행이 있으면 읽지 않는다. 걷어낼 때 enum 한 줄과 McpOAuthGrantStore 만 지운다. MCP_OAUTH_GRANT = 15자.
     */
    MCP_OAUTH_GRANT,
    /**
     * 걷은 종류 — 값은 quvi_user.link_entry_allowed 컬럼으로 옮겼다.
     * 남은 행은 기동 변환(TextStoreOwnedColumnsMigration)만 읽고, 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다.
     * 옛 칸: entityId = userId, fieldName = "allowed", 행이 있으면 허락. 계정 삭제가 함께 지운다. USER_LINK_ENTRY = 15자.
     */
    USER_LINK_ENTRY,
    /**
     * 옛 묘비 — 지운 로그인 id 는 이제 {@code quvi_user.deleted_at} 이 선 행이다. 기동 변환({@code DeletedUserIdConversion})이
     * 읽고, id 를 풀 때 함께 지운다. 쓰는 곳은 없다. entityId = userId, fieldName = "deletedAt", 본문은 삭제 시각(ISO-8601).
     * DELETED_USER_ID = 15자.
     */
    DELETED_USER_ID,
    /** Issue 의 본문. entityId = issueId, fieldName = "body". Universe 해체가 함께 지운다. ISSUE = 5자. */
    ISSUE,
    /**
     * Issue 댓글의 본문. entityId = issueEventId, fieldName = "body" — QuFeed Issue 에 agent 의 Notification 이 남긴 줄은 보낸 그대로의
     * "sent" 도 든다. ISSUE_EVENT = 11자.
     */
    ISSUE_EVENT,
    /**
     * Conversation Trigger(실험) — Universe 마다 정의의 JSON 배열 하나. entityId = universeId, fieldName = "triggers". Trigger 마다
     * entityId = "{universeId}:{triggerId}" 에 알림을 받은 사람의 기록(fieldName = "records")과 마지막 실패 사유("lastErrorReason")가
     * 있다. 실행 상태와 API 발화 기록(옛 배열 안의 "lastAttemptAt"·"runId"·"recentFires" 등)은 quvi_conversation_trigger_run·
     * quvi_conversation_trigger_fire 로, Universe 의 한도(옛 "limits")와 배포의 꺼짐 기록(옛 entityId "deployment", "offUntil")은
     * quvi_universe_config 의 컬럼으로 옮겨 갔고 옛 칸은 ConversationTriggerRunTableMigration·
     * ConversationTriggerOwnedValuesMigration 만 읽는다. 걷어낼 때 enum 한 줄과 conversationtrigger 패키지, 그 표와 컬럼을 지운다.
     * Universe 해체가 함께 지운다. CONVERSATION_TRIGGER = 20자.
     */
    CONVERSATION_TRIGGER,
    /**
     * MCP Event 의 조건 — Universe 마다 JSON 배열 하나. entityId = universeId, fieldName = "conditions". 걷어낼 때 enum 두 줄과
     * mcpevent 패키지만 지운다. Universe 해체가 함께 지운다. MCP_EVENT = 9자.
     */
    MCP_EVENT,
    /**
     * MCP Event 의 구독 본문 — 구독마다 한 칸. entityId = "{universeId}:{구독 id}", fieldName = "body", 본문은 구독 설정과 확인·알림
     * 상태 JSON. 구독이 있다는 것과 기한·마지막으로 받아 간 때·마지막 확인은 quvi_mcp_event_subscription 행이다 — 옛 본문의 그 세
     * 값은 McpEventSubscriptionTableMigration 이 옮긴다. Universe 해체가 접두로 지운다. MCP_EVENT_SUB = 13자.
     */
    MCP_EVENT_SUB,
    /**
     * Notification — Universe 마다 한 칸. entityId = universeId, fieldName = "settings"(받는 곳·조건·보내기 전 조건의 값),
     * "recent"(최근 알림 — 본문·행은 없다). 옛 배포의 "ledger"(장부) 칸은 기동 보정이 표로 옮기고 지운다 — 장부는
     * quvi_notification_daily_sent·quvi_notification_sent_mark·quvi_notification_held_count 가 받는다. 걷어낼 때 enum 한 줄과
     * notification 패키지의 설정·최근 알림만 지운다. Universe 해체가 함께 지운다. NOTIFICATION = 12자.
     */
    NOTIFICATION,
    /**
     * 걷은 종류 — 메일 통로의 SMTP 설정은 quvi_universe_config.notification_mail_relay, 허용 도메인은
     * quvi_universe_config.notification_mail_allowed_domains(둘 다 배포 행) 컬럼으로 옮겼다. 남은 행은 기동
     * 변환(DeploymentSettingsColumnsMigration·SettingColumnsMigration)만 읽고, 지원하는 가장 오래된 release line 이 그 변환을 실으면
     * 걷는다. 옛 칸: entityId = "deployment", fieldName = "relay"·"allowedDomains". NOTIFICATION_MAIL = 17자.
     */
    NOTIFICATION_MAIL,
    /**
     * 걷은 종류 — 배포의 LLM 호출 정책이던 행. 이 서버는 모델을 부르지 않아 읽는 쪽이 없다 — 이미 저장된 행을 읽을 수
     * 있게 값만 남는다. 옛 칸: entityId = "deployment", fieldName = "body". LLM_CALL_POLICY = 15자.
     */
    LLM_CALL_POLICY,
    /**
     * 비정상 조회 모니터링의 규칙 설정 — Universe 마다 한 칸. entityId = universeId, fieldName = "rules"(규칙별 켜기·기준값·알릴 받는
     * 곳 이름). Detection 읽기가 훑은 자리는 quvi_universe_config.detection_cursor_at 컬럼으로, 배포 하한은
     * quvi_universe_config.anomaly_floor(배포 행) 컬럼으로 옮겼다 — 옛 칸(fieldName = "auditCursor" / entityId·fieldName =
     * "floor")은 기동 변환(ReadCursorColumnsMigration·DeploymentSettingsColumnsMigration)만 읽는다. 걷어낼 때 enum 한 줄과 anomaly
     * 패키지의 설정만 지운다. Universe 해체가 함께 지운다. ANOMALY_WATCH = 13자.
     */
    ANOMALY_WATCH,
    /**
     * Semantic Layer 의 Drift Watch 감지 결과 — Universe 마다 한 칸. entityId = universeId, fieldName = "state"(DB Source 마다 마지막
     * 읽기·Drift 목록). 설정(켬/끔·뺀 DB Source)은 quvi_universe_config 의 drift_watch_* 컬럼으로 옮겼다 — 옛 칸(fieldName = "settings")은
     * 기동 변환(DriftWatchSettingColumnsMigration)만 읽는다. 옛 칸 "ignored"(걷어낸 무시)는 기동 보정(RetiredDriftIgnorePurge)만 지운다.
     * Universe 해체가 함께 지운다. SL_DRIFT_WATCH = 14자.
     */
    SL_DRIFT_WATCH,
    /**
     * Starter Question 발화 뽑기의 재료 — Universe 마다. entityId = universeId, field 는 UtteranceDrawStore 가 정한다.
     * 발화 뽑기 칸 수와 수확 시간은 quvi_universe_config.utterance_draw_simple·utterance_draw_compound·
     * utterance_draw_operator_user_id·utterance_harvest_schedule 컬럼으로 옮겼다 — 옛 칸(fieldName = "utteranceSlots"·
     * "utteranceSchedule")은 기동 변환(UtteranceDrawSettingsColumnsMigration)만 읽는다.
     * gold 뽑기 칸 수는 quvi_universe_config.starter_question_draw_count 컬럼으로 옮겼다 — 옛 칸(fieldName = "body",
     * {@code {"count":2}})은 기동 변환(TextStoreOwnedColumnsMigration)만 읽고 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다.
     * 수확이 읽은 지점·마지막으로 시작한 시각은 quvi_universe_config.utterance_harvest_watermark_at·utterance_harvest_attempt_at 컬럼으로 옮겼다 — 옛 칸
     * (fieldName = "utteranceWatermark"·"utteranceAttempt")은 기동 변환(UtteranceHarvestTimesMigration)만 읽는다.
     * Universe 해체가 함께 지운다. STARTER_QUESTION_DRAW = 21자.
     */
    STARTER_QUESTION_DRAW,
    /**
     * 걷은 종류 — 값은 quvi_user.signup_code_id 컬럼으로 옮겼다.
     * 남은 행은 기동 변환(TextStoreOwnedColumnsMigration)만 읽고, 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다.
     * 옛 칸: entityId = userId, fieldName = "signupCodeId", 본문은 코드 id. 계정 삭제가 함께 지운다. SIGNUP_ORIGIN = 13자.
     */
    SIGNUP_ORIGIN,
    /**
     * 걷은 종류 — 값은 quvi_universe_config.chat_* 컬럼으로 옮겼다. 남은 행은 기동 변환(ChatScreenTextColumnsMigration)만 읽고,
     * 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다. 컬럼보다 길어 옮기지 못한 칸은 남고 Universe 해체가 함께 지운다.
     * 옛 칸: entityId = universeId, fieldName = "자리.화면 언어"("emptyHeading.ko" …), 본문은 문구 그대로. CHAT_SCREEN_TEXT = 16자.
     */
    CHAT_SCREEN_TEXT,
    /**
     * 걷은 종류 — 값은 quvi_universe_config.web_search_* 컬럼으로 옮겼다.
     * 남은 행은 기동 변환(TextStoreOwnedColumnsMigration)만 읽고, 지원하는 가장 오래된 release line 이 그 변환을 실으면 걷는다.
     * 옛 칸: entityId = universeId, fieldName = "backend"·"model"·"mcpTool", 본문은 값 그대로. Universe 해체가 함께 지운다.
     * WEB_SEARCH = 10자.
     */
    WEB_SEARCH,
    /**
     * 걷은 종류 — 기동 보정이 끝났다는 표시는 quvi_startup_correction 으로 옮겼다.
     * 남은 행은 StartupCorrections 만 읽고(지난 배포가 끝낸 보정을 다시 돌리지 않으려고), 다음 버전에 걷는다.
     * 옛 칸: entityId = 보정 이름, fieldName = "done"(SchemaLinkingNodeRenameMigration 만 "storedText"), 본문은 "1". MIGRATION = 9자.
     */
    MIGRATION,
    /**
     * 사람이 개인 조정으로 고를 수 있는 모델 — Universe 마다 한 칸. entityId = universeId, fieldName = "body", 본문은
     * {@code [{"modelType","url","modelName","userIds":[…]}]} JSON(userIds 가 없으면 그 범위 전원).
     * 이 서버는 모델을 부르지 않아 읽는 쪽이 없다 — 이미 저장된 행을 읽을 수 있게 값만 남는다. 걷어낼 때 enum 한 줄을
     * 지운다. Universe 해체가 함께 지운다. ALLOWED_LLM_MODELS = 18자.
     */
    ALLOWED_LLM_MODELS,
    /**
     * Approval Request 의 자유 글 — 신청 한 건에 한 칸. entityId = 신청 id, fieldName = "reason"(신청 사유)·"decisionNote"(결정 메모).
     * 나머지 사실은 quvi_approval_request 의 컬럼이다. 지우는 쪽은 사람 삭제와 Universe 해체다. 걷어낼 때 enum 한 줄과
     * ApprovalRequestService 의 읽기·쓰기만 지운다. APPROVAL_REQUEST = 16자.
     */
    APPROVAL_REQUEST,
    /**
     * Pipeline 의 정의 본문(원천·매핑) — entityId = pipelineId, fieldName = "definition", 본문은 JSON. 매핑 칸 목록이 끝없이 늘 수
     * 있어 행이 아니라 여기 둔다. Pipeline 을 지우는 쪽이 같이 지운다. PIPELINE = 8자.
     */
    PIPELINE,
    /**
     * Pipeline 실행 하나가 받은 원본 — entityId = "{runId}:{streamTable}", fieldName =
     * "p{쪽 번호 5자리}", 본문은 받은 그대로의 글(DB 원천이면 행의 JSON 줄들)을 at-rest 키로 봉한 것. DB 원천이면 fieldName =
     * "columns" 에 결과가 칸마다 준 type 을 JSON 으로 곁에 둔다. 최근 실행 몇 개의 것만 남기고 지운다. PIPELINE_RAW = 12자.
     */
    PIPELINE_RAW,
    /**
     * 변환이 곁에 둔 레코드 하나의 원문 — entityId = runId, fieldName = "q{quarantine id}", 본문은 at-rest 키로 봉한 레코드 JSON.
     * 나머지 사실은 quvi_pipeline_quarantine 의 칸이다. 그 실행의 원본과 함께 지운다. PIPELINE_QUARANTINE = 19자.
     */
    PIPELINE_QUARANTINE,
    /**
     * Stream 하나에서 실행이 본 원천 모양의 바뀜 — entityId = "{pipelineId}:{streamTable}", fieldName = "changes", 본문은 새 field
     * 목록과 넓힌 칸의 JSON. 새 field 는 끝없이 늘 수 있어 행이 아니라 여기 둔다. Pipeline 을 지우는 쪽이 같이 지운다.
     * PIPELINE_SHAPE = 14자.
     */
    PIPELINE_SHAPE,
    /**
     * 사람이 Pipeline 에 올린 파일 하나 — entityId = "{pipelineId}:{fileId}", fieldName = "b{조각 번호 5자리}"(압축을 풀고 UTF-8 글로
     * 읽은 본문의 조각, at-rest 키로 봉한 것 — 첫 조각의 첫 줄은 이름·크기·sha256·올린 사람·시각 JSON). 파일은 한 번 올리면 바뀌지 않고
     * 정의가 id 로 가리킨다 — 정의 revision 이 가리키던 파일도 Pipeline 이 지워질 때까지 남는다. 바이너리는 두지 않는다.
     * Pipeline 을 지우는 쪽이 같이 지운다. PIPELINE_FILE = 13자.
     */
    PIPELINE_FILE;

    public String code() {
        return name();
    }
}
