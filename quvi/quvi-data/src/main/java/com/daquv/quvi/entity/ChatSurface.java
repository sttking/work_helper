package com.daquv.quvi.entity;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 고객 화면에서 배포가 켜고 끌 수 있는 자리의 <b>정본 목록</b>. 자리를 더하고 빼는 일은 여기
 * 한 줄이고, 저장은 이름을 키로 한 JSON 한 칸에 모인다 — 자리마다 컬럼을 내면 늘 때마다
 * changeset 이 하나씩 나고 뺄 때는 그것을 되돌리는 changeset 이 또 하나 난다.
 *
 * <p>{@code key} 는 브라우저가 읽는 이름이자 저장 키다. 한 번 정해지면 배포에 남으므로 개명은
 * 이관을 동반한다 — {@code inheritsFrom} 이 그 이관이다: 한 자리를 여럿으로 가를 때 새 자리들은
 * 옛 키에 저장된 값을 이어받는다.
 *
 * <p>{@code defaultFloor} 는 그 자리가 <b>이 축이 생기기 전에 누구에게 보였는가</b>이다. 자리마다
 * 다른 것이 규칙이 아니라 재현이고, 그래서 업그레이드만으로는 어느 배포의 화면도 바뀌지 않는다.
 * 저장은 <b>운영자가 명시한 자리만</b> 담으므로(sparse), 제품 기본값을 나중에 고치면 손대지 않은
 * 배포가 그것을 따라온다 — 전부 적어 두면 첫 저장 한 번에 지금 값이 굳는다.
 *
 * <p>{@code requires} 는 그 자리가 <b>다른 자리에 얹혀 있다</b>는 사실이다. 취향의 상하 관계를
 * 적는 자리가 아니라(그런 부모는 한 번 두었다가 걷었다) <b>부모 없이는 뜻이 없는 자리</b>만
 * 적는다 — 부모가 없으면 실어 보낼 것·그릴 자리·받을 자리가 없어서, 하한선을 아무리 내려도 그
 * 자리는 서지 않는다.
 *
 * <p>자리를 더하는 일은 <b>여기 한 줄이 전부</b>다 — 운영 설정 화면은 이 목록을 API 로 받아
 * 그리므로(`GET /quvi-setting/chat-surfaces`) 키도 의존도 화면에 옮겨 적지 않는다. 읽히는 이름과
 * 설명만 화면이 갖고, 그것이 없는 자리는 키를 이름으로 서되 <b>고를 수는 있다</b>.
 */
public enum ChatSurface {

    // 순서가 곧 운영 설정 화면의 줄 순서다 — 화면은 이 목록을 받은 차례로 그린다. 두 가지가
    // 따라온다: 얹힌 자리(`requires`)는 제 부모들 바로 아래에 두고(부모가 저 위에 있으면 들여쓴
    // 줄이 무엇에 얹혔는지 화면에서 안 읽힌다), 같은 섹션(`ChatSurfaceGroup`)은 붙여 둔다
    // (흩어지면 화면에 같은 섹션 머리가 두 번 선다).

    // ── 코드로 가는 길. 취향으로 얹힌 스위치가 없다 — 종전에 코드가 보이던 사람이 Universe Admin·System Admin 이라
    //    다섯이 같은 선에서 시작한다. 얹힌 자리는 SQL_STEPS 하나뿐이다.
    //    QUERY_BREAKDOWN 은 코드가 아니라 코드를 못 읽는 사람의 것이라 이 선에 서지 않는다.
    SQL_EDITOR("sqlEditor", ChatSurfaceGroup.SQL_AND_CODE, ChatSurfaceFloor.UNIVERSE_ADMIN),
    // 한 답의 SQL 전부(실패 포함)가 제 탭으로 선다 — 끄면 마지막 성공 항목 하나. 그 탭이 서는 자리가 편집기
    // pane 이라 편집기에 얹힌다.
    SQL_STEPS("sqlSteps", ChatSurfaceGroup.SQL_AND_CODE, ChatSurfaceFloor.UNIVERSE_ADMIN, null, "sqlEditor"),
    /**
     * 실행된 SQL 을 한글 조회 기준 표로 푼 것. <b>편집기에 얹혀 있지 않다</b> — 이 표의 독자는
     * SQL 을 못 읽는 사람이고 표는 제 자리에서 제 데이터로 서므로, 편집기가 없어도 뜻이 남는다.
     * 코드로 가는 길과 같은 섹션에 서는 것은 운영자가 "쿼리" 로 찾기 때문이지 얹혀서가 아니다.
     *
     * <p>기본값이 열려 있는 것은 재현이 아니라 결정이다(이 자리는 전에 없었다): 결과표만으로는
     * 맞는 질의였는지 알 수 없고 SQL 원문은 비개발자에게 검증 수단이 아니라, 그 사이를 메우는
     * 것이 이 표다. 기본 접힘이라 결과표로 가는 길을 막지도 않는다.
     */
    QUERY_BREAKDOWN("queryBreakdown", ChatSurfaceGroup.SQL_AND_CODE, ChatSurfaceFloor.EVERYONE),
    /**
     * 이번 질문으로 Semantic Layer 에서 받은 후보와 그중 답의 SQL 이 쓴 것. 조회 기준 표처럼 편집기에 얹혀 있지
     * 않다 — 제 데이터로 서고, 독자가 SQL 을 못 읽는 사람이어도 뜻이 남는다. 기본값이 열려 있는 것은 결정이다
     * (이 자리는 전에 없었다): 답이 어디서 재료를 골라 왔는지가 이 자리 말고는 사용자에게 보이지 않는다.
     */
    ANALYSIS_EVIDENCE("analysisEvidence", ChatSurfaceGroup.SQL_AND_CODE, ChatSurfaceFloor.EVERYONE),
    STREAM_MODE("streamMode", ChatSurfaceGroup.SQL_AND_CODE, ChatSurfaceFloor.UNIVERSE_ADMIN),
    /**
     * 진행 칸의 도구 줄에 도구 이름({@code ExecuteSql})을 그대로 쓰는가. 하한선 아래 사람에게 그 줄은 "데이터를 조회하는
     * 중 → 데이터를 조회했어요" 같은 사람 말로 선다 — 줄이 사라지지 않고 이름만 감춘다.
     *
     * <p>기본값이 admin 인 것은 재현이 아니라 결정이다: 전에는 누구에게나 이름이 보였지만, 이름은 도구를 고치는 사람의
     * 말이라 질문하는 사람에게는 읽히지 않는다. 그래서 이 자리만은 업그레이드가 고객 화면을 바꾼다.
     */
    TOOL_NAMES("toolNames", ChatSurfaceGroup.SQL_AND_CODE, ChatSurfaceFloor.UNIVERSE_ADMIN),
    REPORT_SOURCE("reportSource", ChatSurfaceGroup.SQL_AND_CODE, ChatSurfaceFloor.UNIVERSE_ADMIN),
    DATASET_CHIP("datasetChip", ChatSurfaceGroup.SQL_AND_CODE, ChatSurfaceFloor.UNIVERSE_ADMIN),

    // ── 보고서를 고치는 자리. 옛 `reportEdit` 한 줄에서 갈려 나왔다 — 내용을 고치는 것은 Orchestrator 의 일이라 여기 없다.
    // 제목·데이터셋 편집도 저장을 거친다.
    REPORT_SAVE("reportSave", ChatSurfaceGroup.REPORT_EDITING, ChatSurfaceFloor.EVERYONE, "reportEdit"),
    /**
     * 저장마다 남은 Report Version 을 골라 불러오는 [버전 기록]. 저장에 얹혀 있다 — 불러온 것은 화면 상태라
     * 저장해야 남으므로, 저장이 없으면 불러와도 남길 길이 없다. 기본값이 열려 있는 것은 결정이다(이 자리는
     * 전에 없었다): 고칠 수 있는 사람에게만 서고(읽기 전용 화면엔 안 뜬다) 저장과 같은 사람이 쓴다.
     */
    REPORT_VERSIONS("reportVersions", ChatSurfaceGroup.REPORT_EDITING, ChatSurfaceFloor.EVERYONE, null,
            "reportSave"),
    REPORT_COPY("reportCopy", ChatSurfaceGroup.REPORT_EDITING, ChatSurfaceFloor.EVERYONE, "reportEdit"),

    // ── 보고서를 다시 돌리는 자리. 생성 시각·수동 갱신·자동 갱신 버튼이 이 한 줄을 함께 탄다 — 셋 다 "이 보고서를
    //    다시 돌리는 일과 그것이 마지막으로 돈 때" 를 말하므로 하나만 열면 반쪽 기능이 선다. 자동 갱신은 <b>보고서를 연
    //    화면</b>에만 있다 — 목록에 같은 설정으로 가는 문을 또 두면 창구가 둘이 된다. 운영자가 Universe 안 남의 것을
    //    훑고 멈추는 목록은 이 화면이 아니라 운영 설정에 있어 여기 자리가 없다.
    REPORT_REFRESH("reportRefresh", ChatSurfaceGroup.REPORT_UPDATES, ChatSurfaceFloor.UNIVERSE_ADMIN),
    // ── 화면 밖으로 실어 내는 자리. 앞 셋은 옛 `dataExport` 한 줄이 갈린 것이고 그 값을 이어받는다.
    RESULT_EXPORT("resultExport", ChatSurfaceGroup.DATA_TRANSFER, ChatSurfaceFloor.UNIVERSE_ADMIN, "dataExport"),
    REPORT_EXPORT("reportExport", ChatSurfaceGroup.DATA_TRANSFER, ChatSurfaceFloor.UNIVERSE_ADMIN, "dataExport"),
    REPORT_IMPORT("reportImport", ChatSurfaceGroup.DATA_TRANSFER, ChatSurfaceFloor.UNIVERSE_ADMIN, "dataExport"),
    /**
     * 보고서를 파일로 내려받는 버튼 <b>자체</b>. 코드로 가는 길이 아니다 — 파일에 실리는 것이
     * 질의가 아니라 지금 보이는 화면이라, 내보내기({@link #REPORT_EXPORT})와 달리 감춤·읽기
     * 전용을 타지 않는다. 같은 섹션에 서는 것은 운영자가 찾을 때 "내보내기" 로 찾기 때문이고,
     * 기본 하한선이 이웃과 다른 것이 그 차이다.
     *
     * <p>아래 형식들과 <b>따로</b> 선 이유: 운영자가 묻는 질문이 둘이라 답도 둘이어야 한다 —
     * <i>이 배포는 보고서를 파일로 내보내는가</i>와 <i>내보내되 어느 형식으로 하는가</i>. 형식
     * 줄만 있으면 앞의 질문에 답하려고 형식을 하나씩 꺼야 하는데, 그러면 형식이 늘 때마다 닫아
     * 두었던 배포가 업그레이드만으로 다시 열린다.
     */
    /**
     * 작성란과 agent 가 그림을 받아 모델에 보이는가. 닫히면 그림은 어떤 길로도 모델에 가지 않는다 — 작성란이 그림을 받지 않고,
     * 이미 올라온 그림도 Bash 의 view 가 보이지 않는다. 글자로 바꾸지 못하는 그림 속 개인정보를 받지 않는 길이다: Prefill Judge 가
     * 서지 않는 배포(직접 서빙이 아닌 모델)에서 그림 속 개인정보를 막는 것은 이것뿐이다. 기본값이 열려 있는 것은 재현이다.
     */
    IMAGE_ATTACHMENT("imageAttachment", ChatSurfaceGroup.DATA_TRANSFER, ChatSurfaceFloor.EVERYONE),
    REPORT_DOWNLOAD("reportDownload", ChatSurfaceGroup.DATA_TRANSFER, ChatSurfaceFloor.EVERYONE),
    /** 고쳐 쓰라고 건네는 문서 — 차트가 그림이 아니라 값이 딸린 PPT 기본 차트로 들어간다. */
    REPORT_PPTX("reportPptx", ChatSurfaceGroup.DATA_TRANSFER, ChatSurfaceFloor.EVERYONE, null,
            "reportDownload"),
    /** 고치지 않고 돌려 보는 문서 — 보고 있는 브라우저가 화면을 그대로 그린다. */
    REPORT_PDF("reportPdf", ChatSurfaceGroup.DATA_TRANSFER, ChatSurfaceFloor.EVERYONE, null,
            "reportDownload"),
    /** 받은 사람이 이 제품 없이 여는 화면 한 장 — 숫자가 내보낸 시점에 멈춰 있는 파일 하나다. */
    REPORT_HTML("reportHtml", ChatSurfaceGroup.DATA_TRANSFER, ChatSurfaceFloor.EVERYONE, null,
            "reportDownload"),

    // ── 답이 틀렸다고 말하는 자리. 옛 `myVoc` 한 줄이 내는 자리와 낸 것을 보는 자리로 갈렸다.
    VOC_SUBMIT("vocSubmit", ChatSurfaceGroup.FEEDBACK, ChatSurfaceFloor.EVERYONE, "myVoc"),
    MY_VOC_LIST("myVocList", ChatSurfaceGroup.FEEDBACK, ChatSurfaceFloor.EVERYONE, "myVoc"),
    // ── 승인이 필요한 일(Masking Release)의 신청을 보고 결정하는 자리. 하한선은 줄의 유무만 정한다 — 신청이 받아지는지와
    //    누가 결정하는지는 Approval Rule 이 정하고, 결정 줄은 화면이 그 사람의 capability 를 물어 선다.
    MY_RELEASE_REQUEST("myReleaseRequestList", ChatSurfaceGroup.FEEDBACK, ChatSurfaceFloor.EVERYONE),
    RELEASE_DECISION("releaseDecisionList", ChatSurfaceGroup.FEEDBACK, ChatSurfaceFloor.EVERYONE),

    // ── 화면 둘레와 그 사람의 설정 줄.
    /** 아래 넷만 설정에 줄이 서고 값은 그 사람이 정한다 — 하한선은 줄의 유무만 정한다. */
    CHAT_SIDE("chatSide", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE),
    /**
     * 답의 결과 표가 서는 자리를 고르는 줄 — 결과 패널의 탭에만(기본)이냐 답변 카드 안에도냐. 카드 안을 고르면
     * 패널에 보고서를 연 채 표를 대화에서 읽는다. 데이터 상자는 어느 쪽이든 서서 내보내기·SQL 이 있는 탭으로 가는
     * 길이 끊기지 않는다. 기본값이 열려 있는 것은 결정이다(이 자리는 전에 없었다): 어느 쪽이 나은지는 화면 폭과
     * 그 사람의 일에 달려 있어 배포가 대신 정할 근거가 없다. 줄이 없으면 표는 패널에만 선다.
     */
    RESULT_PLACE("resultPlace", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE),
    /**
     * 화면 언어를 고르는 줄. 값은 chat 설정이 아니라 사용자 행에 있다 — 운영자 console 도 같은 값을
     * 읽는다. 기본값이 모두에게 열린 것은 재현이다: 이 줄이 서기 전에는 sidebar 의 언어 button 이
     * 누구에게나 있었다.
     */
    UI_LANGUAGE("uiLanguage", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE),
    /**
     * 다크 모드를 고르는 줄. 값은 화면 언어처럼 사용자 행에 있어 운영자 console 의 내 계정 모달에서도 고친다. 줄을 숨기면
     * 여기서 바꾸는 손잡이만 없어지고 화면은 그 사람이 고른 값으로 그린다 — 아무 데서도 고르지 못한 사람은 값이 없어 밝다.
     */
    THEME("theme", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE),
    HISTORY("history", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE),
    REPORT_LIST("reportList", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE),
    /**
     * 빈 대화 화면의 Starter Question 블록. 아래 {@link #RECOMMENDATION} 은 답 아래의 후속 추천이라 다른 자리다.
     * 내리면 그 자리에 인사말이 선다. 기본값이 모두에게 열린 것은 재현이다: 이 줄이 서기 전에는 누구에게나 있었다.
     */
    STARTER_QUESTION("starterQuestion", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE),
    RECOMMENDATION("recommendation", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE),
    /**
     * 작성란의 모델 칩 — 답할 모델과 생각 수준을 고르는 자리 전체. 닫으면 칩이 서지 않는다. 기본값이 모두에게 열린 것은 결정이다(이
     * 자리는 전에 없었다): 칩 안의 모델 묶음은 운영자가 연 모델 목록이 이미 정하고, 이 하한선은 그 위에서 칩 자체를 걷는 손잡이다.
     *
     * <p>함정: 닫아도 그 사람이 앞서 고른 조정은 저장된 채 계속 걸린다 — 손잡이만 없어진다.
     */
    MODEL_CHIP("modelChip", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE),
    /**
     * 모델 칩 안의 생각 수준(effort) 묶음 — 값은 그 사람의 언어모델 조정이다. 모델 묶음과 달리 운영자가 여는 목록이 없어 이 하한선이
     * 노브다: 높이면 답마다 비용과 시간이 는다. 칩에 얹혀 있다 — 칩이 없으면 고를 자리가 없다.
     */
    ANSWER_EFFORT("answerEffort", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE, null, "modelChip"),
    /**
     * 옛 질문을 고치는 연필. 이 자리만 <b>지우는 쪽으로</b> 작동한다 — 고치면 그 질문부터 아래가
     * 걷어내진다. 기본값이 열려 있는 것은 재현이 아니라 결정이다(이 자리는 전에 없었다): 고친
     * 질문을 다시 묻는 것은 이미 누구나 하던 일이고, 연필은 그 절차를 줄일 뿐이다.
     */
    MESSAGE_EDIT("messageEdit", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE),
    /**
     * 걷어낸 대화가 남기는 접힌 줄. 내리면 흔적 없이 사라지고(대형 웹 에이전트들의 화면),
     * 두면 "여기서 고쳤고 몇 개가 접혔다"가 남아 대화가 증발한 것으로 보이지 않는다.
     *
     * <p>연필에 얹혀 있다 — 고칠 수 없으면 걷어낼 일도 없어 그릴 것이 없다.
     */
    RETRACTED_TRACE("retractedTrace", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE, null,
            "messageEdit"),
    /**
     * 설정의 업데이트 내역 줄 — 운영자가 업데이트 내역에 모으라고 표시한 그룹의 Announcement 를 모아 본다.
     * 기본값이 닫혀 있는 것은 결정이다(이 자리는 전에 없었다): 그룹을 만들어 채우기 전에는 열어도 빈
     * 목록이라, 채운 배포가 스스로 연다.
     */
    UPDATE_HISTORY("updateHistory", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.NONE),
    /**
     * 설정의 MCP 연결 줄 — 사내 챗봇 같은 밖의 agent 에 이 배포의 데이터 표면을 붙일 주소와, 그 연결로 이 사람이 부를 수 있는
     * 도구. MCP 서버가 꺼진 배포에서는 하한선과 무관하게 서지 않는다(붙일 곳이 없다). 기본값이 모두에게 열린 것은 결정이다
     * (이 자리는 전에 없었다): 주소는 비밀이 아니고 붙인 뒤의 권한은 그 사람 것이라, 막을 것은 이 줄이 아니라 Tool Policy 다.
     * 줄 안의 도구 이름은 {@link #TOOL_NAMES} 의 하한선을 따른다 — SQL·도구 이름이 없는 사람의 세계에 이 줄이 그것을 들이지 않는다.
     */
    MCP_CONNECTION("mcpConnection", ChatSurfaceGroup.PERSONAL, ChatSurfaceFloor.EVERYONE);

    private static final Map<String, ChatSurface> BY_KEY;

    // 갈렸다가 다시 한 줄로 모인 자리 → 갈려 있던 동안 따로 적히던 키들. inheritsFrom 의 반대 방향이다.
    private static final Map<String, List<String>> REJOINED_FROM = Map.of(
            "reportRefresh", List.of("reportManualRefresh", "reportTimestamp", "reportAutoRefresh"));

    static {
        Map<String, ChatSurface> byKey = new LinkedHashMap<>();
        for (ChatSurface surface : values()) {
            byKey.put(surface.key, surface);
        }
        BY_KEY = Collections.unmodifiableMap(byKey);
    }

    private final String key;
    private final ChatSurfaceGroup group;
    private final ChatSurfaceFloor defaultFloor;
    private final String inheritsFrom;
    private final List<String> requires;

    ChatSurface(String key, ChatSurfaceGroup group, ChatSurfaceFloor defaultFloor) {
        this(key, group, defaultFloor, null);
    }

    // 부모를 enum 상수가 아니라 key 로 받는다 — 상수끼리는 서로를 생성자 인자로 못 본다.
    ChatSurface(String key, ChatSurfaceGroup group, ChatSurfaceFloor defaultFloor,
                String inheritsFrom, String... requires) {
        this.key = key;
        this.group = group;
        this.defaultFloor = defaultFloor;
        this.inheritsFrom = inheritsFrom;
        this.requires = List.of(requires);
    }

    public String key() {
        return key;
    }

    /** 운영 설정에서 이 자리가 서는 섹션. 저장되지 않고 하한선 판정에도 안 쓰인다. */
    public ChatSurfaceGroup group() {
        return group;
    }

    public ChatSurfaceFloor defaultFloor() {
        return defaultFloor;
    }

    /** 이 자리가 서려면 함께 참이어야 하는 자리들의 key. 없으면 빈 목록. */
    public List<String> requires() {
        return requires;
    }

    /** 갈리기 전의 키. 갈린 적 없으면 null. */
    public String inheritsFrom() {
        return inheritsFrom;
    }

    /** 모르는 키는 null — 지운 자리의 값이 저장에 남아 있어도 조용히 무시된다. */
    public static ChatSurface byKey(String key) {
        return key == null ? null : BY_KEY.get(key.trim());
    }

    /**
     * 저장된(드문드문한) 값을 <b>모든 자리가 채워진</b> 맵으로 편다. 안 정한 자리는 제 기본값이다.
     *
     * <p>왜 채워서 내보내는가: 화면은 받은 값을 그대로 그린다. 빈 자리를 그대로 주면 선택된 항목이
     * 없는 select 가 되고, 브라우저는 그것을 <b>첫 옵션</b>으로 보여 준다 — 실효값이 무엇이든
     * 화면에는 "Nobody" 라고 적히는 것이다. 보이는 값과 먹는 값이 다른 화면이 이 축이 없애려던
     * 문제이므로, 빈 자리는 여기서 메워 내보낸다.
     */
    public static Map<String, String> resolveAll(Map<String, String> stored) {
        Map<String, String> resolved = new LinkedHashMap<>();
        for (ChatSurface surface : values()) {
            String value = stored == null ? null : stored.get(surface.key);
            // 갈리기 전의 키에 운영자가 정한 값이 있으면 그것을 잇는다 — 안 그러면 닫아 둔 자리가
            // 업그레이드만으로 열린다. 이어받은 값은 다음 저장에 제 키로 적히고 옛 키는 떨어진다
            // (withoutDefaults 는 지금 자리만 센다). ⛔ 옛 키를 다시 자리 이름으로 쓰지 말 것 —
            // 쓰면 그 자리를 고칠 때마다 아직 안 적힌 자식이 따라 움직인다.
            if (value == null && stored != null && surface.inheritsFrom != null) {
                value = stored.get(surface.inheritsFrom);
            }
            if (value == null && stored != null) {
                value = rejoinedValue(stored, surface);
            }
            resolved.put(surface.key,
                    ChatSurfaceFloor.of(value, surface.defaultFloor).name());
        }
        return resolved;
    }

    // 갈린 키들 중 <b>가장 좁은 것</b>을 잇는다 — 하나라도 닫아 둔 배포에서 그 버튼이 업그레이드만으로 다시 열리면
    // 안 된다. 안 적힌 키는 제 기본값으로 센다(적힌 것만 세면 하나를 넓혀 둔 배포가 나머지까지 넓어진다).
    // 이어받은 값은 다음 저장에 제 키로 적히고 갈린 키들은 떨어진다.
    private static String rejoinedValue(Map<String, String> stored, ChatSurface surface) {
        List<String> parts = REJOINED_FROM.getOrDefault(surface.key, List.of());
        if (parts.stream().noneMatch(part -> stored.get(part) != null)) {
            return null;
        }
        return parts.stream()
                .map(part -> ChatSurfaceFloor.of(stored.get(part), surface.defaultFloor))
                .min(Comparator.naturalOrder())
                .map(Enum::name)
                .orElse(null);
    }

    /**
     * 저장 직전에 <b>기본값과 같은 자리를 떨군다</b> — 그래야 저장이 드문드문하게 남고, 제품
     * 기본값을 나중에 고치면 그 자리를 손대지 않은 배포가 따라온다.
     *
     * <p>대가: 운영자가 고른 값이 마침 기본값과 같으면 "고른 적 없음" 과 구별되지 않는다. 그래서
     * 제품 기본값이 바뀌면 그 자리도 함께 움직인다 — 편집 화면은 어차피 실효값을 보여 주므로
     * 운영자에게는 둘이 같은 것으로 보인다.
     */
    public static Map<String, String> withoutDefaults(Map<String, String> resolved) {
        Map<String, String> sparse = new LinkedHashMap<>();
        if (resolved == null) {
            return sparse;
        }
        for (ChatSurface surface : values()) {
            String value = resolved.get(surface.key);
            if (value == null) continue;
            if (ChatSurfaceFloor.of(value, surface.defaultFloor) == surface.defaultFloor) continue;
            sparse.put(surface.key, value);
        }
        return sparse;
    }
}
