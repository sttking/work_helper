package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.agent.common.tool.BranchWriteTools;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * agent 의 도구마다 그것을 싣는 역할. 실리지 않는 도구는 정의도 핸들러도 없다 — 모델이 이름을 지어 불러도 돌 자리가 없다.
 *
 * <p>{@code roles} 는 늘 펼친 집합({@link QuviRole#expand})이다. {@link QuviRole#SL_EDITOR} 는 Semantic Layer 세 단계를 다 뜻한다.
 */
public final class ToolAccess {

    /** agent 에게 자연어로 일을 시킬 수 있는 사람. 이 밖의 사람에게는 콘솔이 슬래시 명령과 자기 custom context 만 연다. */
    public static final Set<QuviRole> AGENT = agent();

    // Access Admin 만 가진 사람이 받는 도구 — 그 역할이 여는 화면(Users·Audit Log·Resources Version)의 것뿐이다. 권한 설정과
    // Resources Version 의 기록은 설정 영역의 것이라 영역마다의 읽는·누르는 역할이 다시 좁힌다. Pipeline 의 기록은 ReadPipelines
    // 의 view 라 그 읽기도 받는다 — 정의와 실행은 System Admin 만 읽어 그 view 말고는 거절된다. 역할을 주는 사람이 대화로
    // Semantic Layer·Issue 를 읽게 되면 주는 사람과 그 역할로 일하는 사람을 가른 것이 무너진다.
    private static final Set<ToolName> ACCESS_ADMIN_SCREENS = Collections.unmodifiableSet(
            EnumSet.of(ToolName.READ_RESOURCES, ToolName.EDIT_RESOURCES, ToolName.READ_PIPELINES,
                    ToolName.READ_AUDIT_LOG));

    // 상태를 바꾸는 일 — Auditor 는 읽고 말만 남긴다.
    private static final Set<QuviRole> WORK = QuviRole.CURATORS;

    // Version 에 정의를 쓰는 일 — Universe Admin 이라도 Editor 가 있어야 한다(VersionWriteGuard 와 같은 줄).
    private static final Set<QuviRole> SL_WRITE = Collections.unmodifiableSet(EnumSet.of(QuviRole.SL_EDITOR));

    // Context 묶음 화면 도구가 받은 설정 영역을 저장하는 사람 — Agent 배선·Tool Tuning·Drift Watch·Masking Exception 은 Universe
    // Admin·System Admin 이 바꾼다. 영역마다의 역할은 영역이 다시 잰다.
    private static final Set<QuviRole> AREA_SAVERS = Collections.unmodifiableSet(
            EnumSet.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN));

    // 설정을 바꾸는 카드 — 어느 영역이든 그 화면의 저장 역할을 가진 사람에게 싣는다: 대부분 Universe Admin·System Admin 이고,
    // Starter Question 과 Fallback Policy Name 은 Semantic Layer 역할도, Users 화면의 영역은 Access Admin 도 저장한다. 영역마다의
    // 역할은 핸들러가 첫 호출에서 다시 재서 누를 수 없는 카드를 세우지 않는다. 어느 영역도 누를 수 없는 사람에게 실으면 세운
    // 카드가 모두 거절된다.
    private static final Set<QuviRole> SETTINGS_WRITE = Collections.unmodifiableSet(
            EnumSet.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.SL_EDITOR, QuviRole.ACCESS_ADMIN));

    private static final Set<QuviRole> LOG_READ = Collections.unmodifiableSet(EnumSet.of(QuviRole.SYSTEM_ADMIN));

    // 조회 목적의 기록을 읽는 역할 — InquiryPurposeController 의 판정과 같은 줄이다(Universe 를 운영하는 사람과 Auditor).
    private static final Set<QuviRole> INQUIRY_PURPOSE_READ = Collections.unmodifiableSet(EnumSet.of(
            QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR));

    // Audit Log 화면을 읽는 역할 — AuditLogController 의 판정과 같은 줄이다.
    private static final Set<QuviRole> AUDIT_LOG_READ = Collections.unmodifiableSet(EnumSet.of(QuviRole.UNIVERSE_ADMIN,
            QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR, QuviRole.ACCESS_ADMIN));

    private static final Map<ToolName, Set<QuviRole>> NEEDS = new EnumMap<>(ToolName.class);

    // 적지 않은 도구는 상태를 바꾸는 일(WORK)로 본다 — 새 도구를 여기 적는 것을 잊으면 Auditor 에게 빠질 뿐 쓰기가 새지 않는다.
    static {
        for (ToolName t : new ToolName[]{ToolName.ASK_USER_QUESTION, ToolName.SKILL,
                // 세션 작업 공간 — 그 대화 안의 파일이라 누구의 정의도 바꾸지 않는다.
                ToolName.BASH, ToolName.WRITE_FILE,
                ToolName.LIST_TABLES, ToolName.GET_TABLE_SCHEMA, ToolName.RETRIEVE_CODE_MAPPING,
                ToolName.LIST_CODE_MAPPING_RUNS, ToolName.EXECUTE_SQL,
                ToolName.LIST_COLUMN_LABELS, ToolName.LIST_DOCUMENTS, ToolName.LIST_CONTEXTS, ToolName.GET_CONTEXT,
                ToolName.READ_EVAL, ToolName.LIST_WORKFLOWS, ToolName.GET_WORKFLOW_TRACE,
                ToolName.LIST_SUGGESTIONS, ToolName.READ_ISSUES, ToolName.READ_VERSIONS,
                ToolName.READ_TRAINING, ToolName.LIST_DECODING_RULES, ToolName.READ_RESOURCES,
                ToolName.READ_QU_FEED, ToolName.READ_PIPELINES, ToolName.READ_PROSPECTOR,
                ToolName.READ_STARTER_QUESTIONS, ToolName.READ_UNIVERSES,
                // Version 수명의 카드 — op switchBranch(세션을 다른 Branch 로 옮기기)는 콘솔의 version 줄과 같은 바닥이라 자연어를
                // 받는 사람이면 옮긴다. 나머지 op 는 화면의 손잡이와 같은 Editor(main 되돌리기·첫 main·옛 main commit 지우기는
                // Approver)라 핸들러가 카드를 세우기 전에 op 마다 잰다 — 여기서 Editor 로 좁히면 옮기기가 빠진다. Pull Request 의 판정·닫기·
                // merge op 는 접기 전 도구들처럼 WORK 라 핸들러가 잰다 — Auditor 는 그 카드를 얻지 않는다.
                ToolName.EDIT_VERSIONS,
                // 판정 카드를 세울 뿐 쓰지도 닫지도 않는다 — [반영]·[버림] 은 판정하는 역할만 받는 서버 길로 간다.
                ToolName.REVIEW_SUGGESTION,
                // 말을 남기는 일 — Issue 의 댓글·Question, 그리고 사람이 판정할 때까지 아무것도 바꾸지 않는 Suggestion. EditIssues 의
                // 나머지 op(초안·수정 카드, 신고자에게 가는 답)는 WORK, Question 의 답은 Inbox 처럼 Editor(ISS-I10)라 핸들러가 잰다.
                ToolName.EDIT_ISSUES, ToolName.SUGGEST_ADD_EVAL_CASE,
                ToolName.SUGGEST_EDIT_EVAL_CASE, ToolName.SUGGEST_DELETE_EVAL_CASE}) {
            NEEDS.put(t, AGENT);
        }
        AgentSuggestionService.SUGGEST_TOOLS.keySet()
                .forEach(name -> ToolName.of(name).ifPresent(t -> NEEDS.put(t, AGENT)));
        for (ToolName t : new ToolName[]{ToolName.ADD_EXPRESSION, ToolName.EDIT_EXPRESSION, ToolName.DELETE_EXPRESSION,
                ToolName.EDIT_COLUMN, ToolName.EDIT_TABLE, ToolName.ADD_JOIN, ToolName.EDIT_JOIN, ToolName.DELETE_JOIN,
                ToolName.SET_COLUMN_VISIBILITY, ToolName.EDIT_DOCUMENT, ToolName.DELETE_TABLE, ToolName.DELETE_COLUMN,
                // 프롬프트·도구·response format·universe 소유 Memory·Skill 도 Version 에 쓰는 정의다 — 그것이 인용하는 정의와 함께
                // 바뀐다. 쓰기를 막는 것은 VersionWriteGuard 다(턴의 신원이 ThreadContextTaskDecorator 로 tool thread 까지 따라간다) —
                // 여기서는 그 검사에 막힐 도구를 모델에게 싣지 않을 뿐이다.
                ToolName.ADD_CONTEXT, ToolName.EDIT_CONTEXT, ToolName.DELETE_CONTEXT,
                // Branch 를 여는 일 — 화면의 Branch 만들기와 같은 줄이다.
                ToolName.CREATE_BRANCH,
                // Decoding Rule 도 Version 의 값이다.
                // EditDecodingRules 의 Column Profile 수집(op)은 Maintainer 만 누른다 — Maintainer 는 Editor 를 펼쳐 갖고, 핸들러가 카드 전에
                // 잰다. ListDecodingRules 의 Column Profile 값(view)은 curator 만 읽는다 — 그 view 는 핸들러가 잰다.
                ToolName.EDIT_DECODING_RULES}) {
            NEEDS.put(t, SL_WRITE);
        }
        // Document Query 는 Document 탭의 ListDocuments view·EditDocument op 라 그 둘의 줄을 따른다 — 지금 Index 단추도 화면에서
        // Semantic Layer 역할에게만 선다.
        // ImportTables 는 적지 않는다(WORK): 표를 고르지 않은 source db 의 Physical Table 목록(원본 DB 의 catalog 읽기)은 화면에서
        // Auditor 에게만 닫혀 있고, 들이기는 Version 에 쓰는 Editor 의 일이라 핸들러가 잰다. 컨트롤러를 직접 부르므로 URL 의 역할
        // 문은 지나지 않는다 — 이 두 곳이 그 문이다.
        // 로그 ring 은 JVM 전체의 줄이라 Universe 로 좁히지 못한다 — Slow Log 화면(/logs)과 같은 사람만 읽는다.
        NEEDS.put(ToolName.GET_LOG, LOG_READ);
        // 읽기지만 모든 읽는 사람의 것이 아니다 — Semantic Layer 역할만 가진 사람에게 화면이 열리지 않는다.
        NEEDS.put(ToolName.READ_AUDIT_LOG, AUDIT_LOG_READ);
        NEEDS.put(ToolName.READ_INQUIRY_PURPOSES, INQUIRY_PURPOSE_READ);
        NEEDS.put(ToolName.EDIT_RESOURCES, SETTINGS_WRITE);
        NEEDS.put(ToolName.EDIT_QU_FEED, SETTINGS_WRITE);
        NEEDS.put(ToolName.EDIT_PIPELINES, SETTINGS_WRITE);
        NEEDS.put(ToolName.EDIT_PROSPECTOR, SETTINGS_WRITE);
        NEEDS.put(ToolName.EDIT_STARTER_QUESTIONS, SETTINGS_WRITE);
        // EditTraining 은 적지 않는다(WORK) — Training Run 을 시작하고 Decision Head 를 두고 지우는 것은 Universe 의 행을 바꾸는 운영
        // 일이다. Training Example 과 판정 방식은 Version 의 값이라 그 op 만 핸들러가 Editor 를 잰다(답 고르기 카드는 누르는 사람이 이
        // 역할로 Branch 에 쓴다). 판정 방식은 node 배선이라, 누를 때 핸들러가 화면처럼 Universe Admin 을 다시 잰다.
        // EditUniverses 도 적지 않는다(WORK) — op 마다의 역할(조립·해체는 System Admin, 이름·배정·Assignment Condition 은 그
        // Universe 의 Universe Admin 도)은 핸들러가 카드 전에 재고, 누를 때 Universe service 가 그 사람의 역할로 다시 잰다.
    }

    // Code Mapping 의 쓰기는 Editor 가 받는다 — 정의와 직접 입력 값도 Semantic Layer 의 길을 간다(CM-C7). 사람이 누르는 수집은
    // Maintainer 만 하는데 그것은 op 이라 핸들러가 부를 때 잰다.
    static {
        NEEDS.put(ToolName.EDIT_CODE_MAPPINGS, SL_WRITE);
    }

    public enum Access {
        /** 그대로 싣는다. */
        LOAD,
        /** 이 도구 대신 짝인 Suggest 도구를 싣는다 — 같은 인자로 Suggestion 을 남기고 아무것도 쓰지 않는다. */
        SUGGEST,
        /** 싣지 않는다. */
        HIDE
    }

    private ToolAccess() {
    }

    private static Set<QuviRole> agent() {
        Set<QuviRole> agent = EnumSet.copyOf(QuviRole.CURATION_READERS);
        agent.add(QuviRole.ACCESS_ADMIN);
        return Collections.unmodifiableSet(agent);
    }

    public static boolean mayConverse(Set<QuviRole> roles) {
        return roles.stream().anyMatch(AGENT::contains);
    }

    /**
     * Universe 의 운영·Semantic Layer 기록을 읽는 사람인가 — 대화하는 사람 가운데 Access Admin 만 가진 사람이 아니다. Branch 처럼
     * 도구가 아니라 대화 자리에 붙은 큐레이션 손잡이(콘솔의 version 줄, MCP 의 /branch)가 이것으로 잰다.
     */
    public static boolean readsCuration(Set<QuviRole> roles) {
        return roles.stream().anyMatch(QuviRole.CURATION_READERS::contains);
    }

    /**
     * Suggest 짝이 자리에 서는 화면 도구를 그 화면의 설정 영역 때문에 함께 싣는가. 실려도 {@code area} 를 단 호출만 영역으로 가고,
     * {@code area} 없는 호출은 Suggest 짝처럼 Suggestion 을 남긴다 — 정의 쓰기는 여전히 Semantic Layer level 의 것이다.
     */
    public static boolean loadsForAreasOnly(String toolName, Set<QuviRole> roles) {
        return of(toolName, roles) == Access.SUGGEST
                && ToolName.of(toolName).filter(BranchWriteTools.AREA_HOSTS::contains).isPresent()
                && roles.stream().anyMatch(AREA_SAVERS::contains);
    }

    /**
     * @param toolName node 에 배선된 이름. 내장 도구가 아닌 것(운영자가 붙인 MCP 도구)은 무엇을 하는지 모르므로 상태를 바꾸는
     *                 일과 같게 본다
     */
    public static Access of(String toolName, Set<QuviRole> roles) {
        if (!mayConverse(roles)) {
            return Access.HIDE;
        }
        if (!readsCuration(roles)) {
            return ToolName.of(toolName).filter(ACCESS_ADMIN_SCREENS::contains).isPresent() ? Access.LOAD : Access.HIDE;
        }
        Set<QuviRole> needs = ToolName.of(toolName).map(t -> NEEDS.getOrDefault(t, WORK)).orElse(WORK);
        if (roles.stream().anyMatch(needs::contains)) {
            return Access.LOAD;
        }
        return AgentSuggestionService.suggestOf(toolName) != null ? Access.SUGGEST : Access.HIDE;
    }
}
