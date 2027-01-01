package com.daquv.quviagent.relay;

import java.time.Instant;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 감사 한 줄. 글자 값은 이름·id·코드뿐이고 도구 인자·결과·서버가 쓴 문구는 크기로만 남는다. {@code CONTEXT_READ} 는 서버의
 * Semantic Context(instructions·Skill 목록·Skill 본문)와 Conversation Trigger 가
 * 읽거나 구독한 자원의 읽기이고 {@code tool} 에 무엇을 읽었는지({@code context}·{@code skill}·{@code resource}·{@code subscription})만 둔다.
 *
 * @param actor       행위자 — 도구 호출이면 대화 소유자, 결정이면 결정을 누른 사람
 * @param code        결과의 짧은 코드(예: {@code OK}, {@code MCP_TOOL_ERROR}, {@code NOT_OWNER}). 자유 글이 아니다
 * @param argBytes    도구 인자의 JSON 크기. 해당 없으면 null
 * @param resultBytes 오케스트레이터에 돌려준 결과의 크기. 해당 없으면 null
 * @param app         호출을 낸 앱의 id — 사람이 앱 화면에서 일으킨 도구 호출·확인이면 있고, 그 밖은 null
 * @param tokenId     호출이 서버에 실어 보낸 token 의 {@code jti} — 서버의 Audit Log 줄도 같은 값을 든다. 보낸 것이 없으면 null
 * @param basis       그 일이 무엇에 따라 돌았거나 막혔는가(BND-C1). 주지 않으면 행위가 말하는 것이고, 그것도 없으면 null
 * @param blocked     경계가 막았는가 — 사람의 거절과 도중의 실패는 막힌 것이 아니다(BND-I6)
 * @param callId      호출 하나의 id — 서버에 {@code X-Request-Id} 로 실려 서버의 줄이 요청 ID 로 든다. 서버를 부르지 않은 줄은 null
 */
public record AuditEntry(Instant at, String sessionId, String workflowId, String actor, Action action, String tool,
                         String confirmationId, String code, Integer argBytes, Integer resultBytes, String app,
                         String tokenId, String callId, Basis basis, boolean blocked) {

    /** 그 일의 근거(BND-C1) — 줄에는 {@link #word} 로 남는다. */
    public enum Basis {
        /** Organization Limit 이 막았거나, 물음의 줄이면 묻게 했다. */
        LIMIT,
        /** 데스크톱 앱이 제 판정으로 막았다. */
        APP,
        /** 제품이 막았다. */
        PRODUCT,
        /** 사람이 이 일 하나를 정했다 — 승인·거절·답하지 않음, 또는 스스로 닫아 두었다. */
        PERSON,
        /** 사람이 전에 해 둔 허용으로 돌았다. */
        ALLOWANCE,
        /** 묻는 규칙이 없어 돌았다. 물음의 줄이면 도구·서버·경계의 규칙이 묻게 했다. */
        RULE;

        public String word() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public AuditEntry(Instant at, String sessionId, String workflowId, String actor, Action action, String tool,
                      String confirmationId, String code, Integer argBytes, Integer resultBytes, String app,
                      String tokenId, String callId) {
        this(at, sessionId, workflowId, actor, action, tool, confirmationId, code, argBytes, resultBytes, app, tokenId,
                callId, null, false);
    }

    /** 같은 줄에 근거를 적는다. */
    public AuditEntry because(Basis ground) {
        return new AuditEntry(at, sessionId, workflowId, actor, action, tool, confirmationId, code, argBytes, resultBytes,
                app, tokenId, callId, ground, blocked);
    }

    /** 같은 줄이 {@code ground} 에 막힌 것으로 남는다. */
    public AuditEntry blockedBy(Basis ground) {
        return new AuditEntry(at, sessionId, workflowId, actor, action, tool, confirmationId, code, argBytes, resultBytes,
                app, tokenId, callId, ground, true);
    }

    public AuditEntry(Instant at, String sessionId, String workflowId, String actor, Action action, String tool,
                      String confirmationId, String code, Integer argBytes, Integer resultBytes) {
        this(at, sessionId, workflowId, actor, action, tool, confirmationId, code, argBytes, resultBytes, null);
    }

    public AuditEntry(Instant at, String sessionId, String workflowId, String actor, Action action, String tool,
                      String confirmationId, String code, Integer argBytes, Integer resultBytes, String app) {
        this(at, sessionId, workflowId, actor, action, tool, confirmationId, code, argBytes, resultBytes, app, null,
                null);
    }

    public enum Action {
        // PC call — 등록한 서버가 사람의 PC 에 맡긴 일(SHL-C11). 행위자는 그 사람, tool 은 pc-call:<종류>:<서버>, callId 는 호출, code 는 한 일
        // (created·approved·rejected·done·failed·expired·flagged·cancelled, 물은 원격 호출은 created 뒤에 asked:<이유의 종류>.…). 사람이 눌렀는지·전에 허용했는지·앱이나 한도가 막았는지는 basis 가 말한다. 인자와 출력은 고객 것이라 싣지 않는다.
        // PC 파일의 것은 앱이 가져간 뒤로 <서버> 자리에 PC 의 이름이 서고, code 가 파일 수(done:files:<n>)를, resultBytes 가 읽은 크기를 말한다.
        // 앱의 창에서 막거나 푼 것은 대화 없이 pc-file-list:<block|unblock>:<PC>, code 는 done:places:<n>.
        PC_CALL,
        TOOL_CALL, TOOL_RESULT, CONTEXT_READ, CONFIRMATION_REQUESTED, CONFIRMATION_APPROVED, CONFIRMATION_REJECTED,
        CONFIRMATION_EXPIRED, CONFIRMATION_CANCELLED, CONFIRMATION_DENIED,
        // 보관 기간 정리가 줄을 지웠다 — 행위자는 audit-log-retention, 자른 시각은 code 에 있다.
        AUDIT_LOG_PURGE,
        // 보관 기간이 지난 대화를 지웠다 — 행위자는 conversation-retention, code 는 자른 시각(before:<시각>), tool 은 지운 수(sessions:<n>.turns:<n>).
        CONVERSATION_PURGE,
        // 요청한 사람이 턴의 답을 대화에 공유했다 — 행위자·대화·턴뿐이고 글은 없다.
        MESSAGE_SHARED,
        // 앱의 호스트가 앱이 넘긴 파일을 사람이 승인해 저장했다 — tool 은 file:<형식>, resultBytes 는 크기, app 은 그 앱.
        // 파일 이름과 내용은 앱이 쓴 글이라 싣지 않는다.
        FILE_SAVED,
        // 사람이 대화를 지웠다(그 사람이 대화에서 나간다 — 줄은 남는다). code 는 LEFT(다른 참가자가 남았다)·HIDDEN(마지막 사람이었다).
        SESSION_DELETED,
        // 기본 채팅이 자기가 연 대화를 끝내 목록에서 뺐다 — 행위자는 그 사람이고 아무것도 지우지 않는다.
        SESSION_FINISHED,
        // 사람이 질문을 고치며 그 말부터 아래를 물렸다 — workflowId 는 물린 말이 든 Workflow, code 는 새로 물러난 Workflow 수.
        MESSAGES_RETRACTED,
        // 로그인과 토큰 — 행위자는 그 계정, tool 은 들어온 문(password·idp·second-factor·client id), code 는 결과·거절 이름.
        // LOGOUT 만 tool 이 세션이 끝난 사연이다(user·timeout·pushed_out·allowed_email_removed).
        // IDP_ROLES_SYNCED 는 행위자가 IdP, tool 이 user:<id> 다.
        // 남이 끊은 GRANT_REVOKED 는 행위자가 끊은 관리자나 scim, tool 이 user:<id>, code 가 까닭(PASSWORD_RESET·ACCOUNT_DELETED·
        // ALLOWED_EMAIL_REMOVED)이다.
        LOGIN, LOGIN_REFUSED, LOGOUT, SIGNUP, PASSWORD_CHANGED, SECOND_FACTOR_ENROLLED, IDP_BOUND, IDP_ROLES_SYNCED,
        TOKEN_ISSUED, TOKEN_REFUSED, GRANT_REVOKED,
        // 사람이 MCP Server 를 자기 계정으로 연결했거나 끊었다 — tool 은 mcp-server:<등록한 이름>(자기 것으로 등록한 서버면 my_<이름>, 어느 등록에도
        // 없으면 not_registered — 주소는 싣지 않는다), code 는 connect·disconnect·
        // refused(서버가 연결을 더는 받지 않아 버렸다). 관리자가 남의 것을 끊었으면 disconnect:<그 사람>. 토큰과 서버 쪽 계정은 싣지 않는다.
        MCP_CONNECTION_CHANGED,
        // 사람이 자기 계정을 고쳤다 — 행위자는 그 계정, tool 은 account, code 는 결과·거절 이름. 이름의 글은 싣지 않는다.
        NAME_CHANGED, SECOND_FACTOR_DISABLED, RECOVERY_CODES_REPLACED, ACCOUNT_CHANGE_REFUSED,
        // System Admin 이 서명 키를 당장 갈았다 — tool 은 signing-key, code 는 새 kid.
        SIGNING_KEY_ROTATED,
        // 권한 — 행위자는 바꾼 Access Admin 또는 거절된 사람, tool 은 Custom Role(custom-role:<id>) 또는 권한 이름, code 는 바꾼 종류
        // 또는 거절 이름. IdP 로그인이 내장 역할·Custom Role 보유를 간 것은 IDP_ROLES_SYNCED 한 줄이다.
        CUSTOM_ROLE_CHANGED, PERMISSION_REFUSED,
        // 모두가 딛는 것을 바꿨다 — tool 은 바꾼 것(app:<id>·announcement:<id>·announcement-group:<id>), code 는 바꾼 종류.
        // Announcement 의 문구는 싣지 않는다. PRESET_CHANGED 는 더 쓰지 않는다 — 프리셋이 걷히기 전에 남은 줄(preset:<id>:<층>)을
        // 읽는다.
        PRESET_CHANGED, APP_CHANGED, ANNOUNCEMENT_CHANGED,
        // 공지방을 만들거나 바꿨다, 또는 방 하나를 에이전트가 읽지 않게(읽게) 했다 — tool 은 room:<방>, code 는 create·change·
        // agentsClosed·agentsOpened. 방의 이름과 말은 싣지 않는다.
        ROOM_CHANGED,
        // quring 에 밖의 MCP Server 를 등록했거나 뺐다 — tool 은 mcp-server:<이름>, code 는 register·remove. 주소는 싣지 않는다.
        MCP_SERVER_CHANGED,
        // MCP Server 의 도구에 Tool Screen 을 붙이거나 고치거나 지우거나 되돌렸다 — tool 은 tool-screen:<서버>:<도구>, code 는
        // attach·edit·remove·restore. HTML 은 싣지 않는다.
        TOOL_SCREEN_CHANGED,
        // 누구에게 어떤 순서로 묻는지가 바뀌었다 — tool 은 ask-order:<id>, code 는 create·update·delete. 이름과 사람은 싣지 않는다.
        ASK_ORDER_CHANGED,
        // Ask Order 로 물은 일이 움직였다 — 행위자는 물은 사람(started·unanswered·nobody·withdrawn)이거나 그 일이 닿은 사람(asked·skipped:<이유>·
        // passed·answered·refused), tool 은 ask:<id>:order:<id>. 물은 글과 답은 싣지 않는다.
        ASK_MOVED,
        // 다시 묻지 않기를 만들었거나 끝냈다 — 행위자는 그 사람, 거둔 사람, 대화에서 내보낸 사람, 또는 allowance-period·conversation-left, tool 은 allowance:command:<서버>, PC 의 자리를
        // 끝낸 것은 allowance:pc-place:<허용 id>, code 는
        // give·withdrawn·lapsed·none-kept·closed(조직의 한도가 그 서버나 PC 의 것을 닫았다)·left(그 사람이 그 대화에서 나갔다), callId 는 그것을 고른 승인의 PC call. 명령의 글은 싣지 않는다.
        ALLOWANCE_CHANGED,
        // System Admin 이 배포 전체의 설정을 바꿨다 — tool 은 바꾼 것(setting:web-search), code 는 바꾼 값의 이름(백엔드). 키·검색어는 싣지 않는다.
        SETTING_CHANGED,
        // 사람·역할 관리 — 행위자는 바꾼 관리자, tool 은 대상(user:<id>·signup-code:<id>·role-idp-mappings), code 는 바꾼 종류.
        // 비밀번호·코드 원문은 싣지 않는다 — 바뀌었다는 것만 남는다.
        ACCOUNT_CHANGED, SIGNUP_CODE_CHANGED, ROLE_IDP_MAPPING_CHANGED,
        // 화면 점검 문이 계정을 들이는 정도가 바뀌었다 — 행위자는 바꾼 Access Admin, tool 은 user:<id>, code 는 앞 값:뒤 값
        // (역할을 받아 전체가 읽기 전용으로 내려간 줄은 끝에 :roles).
        UI_PROBE_CHANGED,
        // Orchestrator 의 memory·skill(custom context) — tool 은 대상(custom-context:<organization|person>:<item id>·
        // custom-context-change:<id>·custom-context-commit:<사람>·custom-context-import), code 는 한 일(create·edit·on·off·delete·
        // commit·restore·request·approve·decline·cancel·import·setting) 또는 거절 이름. 이름·본문·적용 조건은 싣지 않는다.
        CUSTOM_CONTEXT_CHANGED, CUSTOM_CONTEXT_REFUSED,
        // 마켓의 앱·skill — tool 은 대상(market:<app|skill>:<항목 id>, 거절은 market:<항목 id>·올리기의 거절은 market:<app|skill>), code 는 한 일
        // (put-up·pick·unpick·move-on·follow·hold·save·revert·requirements·take-down·propose:<번호>·take:<번호>·decline:<번호>·
        // withdraw:<번호>·offer·offer-withdrawn·accept·decline-offer·set-maintainer) 또는 거절 이름. 이름·본문·번들은 싣지 않는다.
        MARKET_CHANGED, MARKET_REFUSED,
        // Group 과 계정이 지닌 Request Attribute — 행위자는 바꾼 사람(IdP 가 준 값을 버린 줄은 그 계정), tool 은 대상(group:<id>·
        // user:<id>), code 는 바꾼 종류(create·rename·delete·members·universes·restrictions·join-condition·set·remove·
        // first-start) 또는 거절 이름. 속성의 값은 싣지 않는다.
        GROUP_CHANGED, REQUEST_ATTRIBUTE_CHANGED, REQUEST_ATTRIBUTE_REFUSED,
        // SCIM 이 사람·IdP group 을 바꿨거나 거절됐다 — 행위자는 scim, tool 은 대상(user:<id>·group:<id>·token), code 는 한 일
        // (create·replace·patch·stop·restore·delete·members) 또는 거절 이름. 받은 값은 싣지 않는다.
        SCIM_PROVISIONED, SCIM_REFUSED,
        // Access Admin 이 SCIM 토큰을 내거나 걷었고(code issue·revoke), IdP 의 값이 무엇으로 지녀지는지 바꿨다(tool idp-mappings).
        // 토큰은 싣지 않는다.
        SCIM_TOKEN_CHANGED, IDP_MAPPING_CHANGED,
        // 서버 화면의 관리자가 누가 무엇을 쓰는지 바꿨다 — tool 은 대상(domain-user:<도메인>:<계정>·box-switch:<박스>·
        // person-box-switch:<계정>·domain-account:<도메인>:<shared|agent>·domain-host-key:<도메인>·always-ask:<customer|fleet>:<서버>),
        // code 는 한 일(add·remove·on·off·set·forget, 원격 서버에서 읽은 계정은 set:from:<서버> 이고 callId 가 읽은 명령의 PC call).
        // 보관 계정의 비밀과 패턴의 글은 싣지 않는다 — 패턴은 argBytes 에 크기만.
        SERVER_ACCESS_CHANGED,
        // 밖의 client 가 quring 의 MCP 면에서 Audit Log 를 읽었거나 내려받았다(읽기 도구·내보내기 도구·그 주소의 읽기) — tool 은
        // 도구 이름, code 는 결과·거절 이름, resultBytes 는 내준 크기. 고른 조건은 싣지 않는다.
        AUDIT_LOG_READ, AUDIT_LOG_READ_REFUSED;

        /** 거절을 남기는 행위만 거짓이다 — 다른 행위도 경계가 막았으면 {@link #blocked} 로 막힌 줄이 된다. */
        public boolean allowed() {
            return this != CONFIRMATION_DENIED && this != LOGIN_REFUSED && this != TOKEN_REFUSED
                    && this != PERMISSION_REFUSED && this != ACCOUNT_CHANGE_REFUSED && this != CUSTOM_CONTEXT_REFUSED
                    && this != REQUEST_ATTRIBUTE_REFUSED && this != SCIM_REFUSED && this != AUDIT_LOG_READ_REFUSED
                    && this != MARKET_REFUSED;
        }
    }

    private static final Pattern SAFE = Pattern.compile("[^A-Za-z0-9_.:-]");
    // 행위자는 user_id(로그인 id) 라 '@' 를 지키고 그 칸의 길이까지 둔다 — 접으면 다른 사람과 같아 보인다.
    private static final Pattern SAFE_ACTOR = Pattern.compile("[^A-Za-z0-9_.:@+-]");
    private static final int MAX_FIELD = 64;
    private static final int MAX_ACTOR = 100;

    public AuditEntry {
        // 호출자가 준 값이 한 줄 로그를 깨거나 글을 실어 나르지 못하게 이름꼴로 접는다.
        sessionId = safe(sessionId);
        workflowId = safe(workflowId);
        actor = fold(actor, SAFE_ACTOR, MAX_ACTOR);
        tool = safe(tool);
        confirmationId = safe(confirmationId);
        code = safe(code);
        app = safe(app);
        tokenId = safe(tokenId);
        callId = safe(callId);
        // 감사는 부르는 쪽에 던지지 않는다 — 행위가 비었으면 쓸 때 실패해 로그로 남는다.
        basis = basis == null && action != null ? usual(action, confirmationId) : basis;
        blocked = blocked || action != null && !action.allowed();
    }

    // 확인의 줄은 누가 정했는지를 행위가 이미 말한다. 끝난 호출은 확인을 지났으면 사람이, 아니면 묻는 규칙이 없어 돈 것이다.
    private static Basis usual(Action action, String confirmationId) {
        return switch (action) {
            case CONFIRMATION_APPROVED, CONFIRMATION_REJECTED, CONFIRMATION_EXPIRED, CONFIRMATION_CANCELLED -> Basis.PERSON;
            case CONFIRMATION_REQUESTED -> Basis.RULE;
            case CONFIRMATION_DENIED -> Basis.PRODUCT;
            case TOOL_RESULT -> confirmationId == null ? Basis.RULE : Basis.PERSON;
            default -> null;
        };
    }

    private static String safe(String value) {
        return fold(value, SAFE, MAX_FIELD);
    }

    private static String fold(String value, Pattern unsafe, int max) {
        if (value == null) {
            return null;
        }
        String folded = unsafe.matcher(value).replaceAll("_");
        return folded.length() <= max ? folded : folded.substring(0, max);
    }
}
