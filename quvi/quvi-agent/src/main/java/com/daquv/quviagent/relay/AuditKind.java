package com.daquv.quviagent.relay;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.daquv.quviagent.relay.AuditEntry.Action;

/**
 * 감사 줄의 행위 종류 — 화면의 표시·거르기·세기가 모두 이 표 하나를 읽는다. 종류는 저장하지 않고 읽을 때 verb 로 가른다.
 *
 * <p>함정: 표에 없는 verb(지금 enum 에 없는 옛 줄 포함)는 {@link #OTHER} 다. 새 {@link Action} 은 여기 한 줄을 더해야 기본
 * 보기(바뀐 것·막힌 것)에 들어온다 — {@code AuditKindTest} 가 빠진 것을 잡는다.
 */
public enum AuditKind {
    EDIT, ROLE, WRITE, LOGIN, READ, OTHER;

    private static final Map<Action, AuditKind> RULES = new EnumMap<>(Action.class);

    static {
        rule(EDIT, Action.PRESET_CHANGED, Action.APP_CHANGED, Action.SIGNING_KEY_ROTATED, Action.SETTING_CHANGED,
                Action.ANNOUNCEMENT_CHANGED);
        rule(EDIT, Action.SIGNUP_CODE_CHANGED);
        // 누가 읽고 쓰는 방인지, 에이전트가 읽는 방인지를 바꾼다.
        rule(EDIT, Action.ROOM_CHANGED);
        // 모든 앱이 부를 수 있는 서버 목록을 바꾼다 — 앱을 바꾼 것과 같은 쪽이다.
        rule(EDIT, Action.MCP_SERVER_CHANGED);
        // 사람의 에이전트가 그 사람의 이름으로 부를 수 있는 서버가 늘거나 준다.
        rule(EDIT, Action.MCP_CONNECTION_CHANGED);
        rule(EDIT, Action.ALLOWANCE_CHANGED);
        // 모든 대화에서 그 도구의 결과가 서는 모습을 바꾼다.
        rule(EDIT, Action.TOOL_SCREEN_CHANGED);
        // 누가 누구의 에이전트에게 질문을 받는지를 바꾼다.
        rule(EDIT, Action.ASK_ORDER_CHANGED);
        // memory·skill 의 바꿈·commit·되돌림·가져오기와 그 Approval Request — 거절도 같은 쪽이다(막힌 줄은 늘 보인다).
        rule(EDIT, Action.CUSTOM_CONTEXT_CHANGED, Action.CUSTOM_CONTEXT_REFUSED);
        // 마켓의 올리기·구독·revision·수정 제안·유지 담당 — 남의 턴과 앱 칸에 닿는 것을 바꾼다. 거절도 같은 쪽이다.
        rule(EDIT, Action.MARKET_CHANGED, Action.MARKET_REFUSED);
        // 관리자가 계정을 고친 것은 역할 보유·정지를 함께 바꾸고, IdP 역할 매핑은 누가 어떤 역할을 받는지를 바꾼다 — 둘 다 권한 쪽이다.
        // 점검 문이 계정을 어디까지 들일지도 그 계정이 할 수 있는 일을 바꾼다.
        rule(ROLE, Action.CUSTOM_ROLE_CHANGED, Action.ACCOUNT_CHANGED, Action.ROLE_IDP_MAPPING_CHANGED,
                Action.UI_PROBE_CHANGED);
        // Group 의 구성원·닿는 Universe 와 계정의 Request Attribute 는 누가 어떤 데이터를 읽는지를 바꾼다 — 권한 쪽이다.
        rule(ROLE, Action.GROUP_CHANGED, Action.REQUEST_ATTRIBUTE_CHANGED, Action.REQUEST_ATTRIBUTE_REFUSED);
        // 고객사 도메인을 쓸 수 있는 사람, 사내 박스의 스위치, 보관 계정·호스트 키 고정, 항상 승인받기 패턴은 누가 어느 서버에서 어떤 계정으로
        // 무엇을 묻지 않고 돌리는지를 바꾼다 — 권한 쪽이다.
        rule(ROLE, Action.SERVER_ACCESS_CHANGED);
        // SCIM 은 관리자처럼 사람·IdP group 을 바꾸고, 그 토큰과 IdP 값의 매핑은 누가 무엇을 받는지를 정한다 — 같은 쪽이다.
        rule(ROLE, Action.SCIM_PROVISIONED, Action.SCIM_REFUSED, Action.SCIM_TOKEN_CHANGED, Action.IDP_MAPPING_CHANGED);
        // 사람의 PC 에서 일이 돈다 — 쓰기와 같은 쪽이다.
        rule(WRITE, Action.PC_CALL);
        rule(WRITE, Action.CONFIRMATION_REQUESTED, Action.CONFIRMATION_APPROVED, Action.CONFIRMATION_REJECTED,
                Action.CONFIRMATION_EXPIRED, Action.CONFIRMATION_CANCELLED, Action.CONFIRMATION_DENIED);
        // IdP 역할 맞추기는 IdP 로그인마다 바뀐 것이 없어도 한 줄이라 로그인 쪽이다 — 역할이면 기본 보기를 로그인으로 덮는다.
        rule(LOGIN, Action.LOGIN, Action.LOGIN_REFUSED, Action.LOGOUT, Action.SIGNUP, Action.PASSWORD_CHANGED,
                Action.SECOND_FACTOR_ENROLLED, Action.IDP_BOUND, Action.IDP_ROLES_SYNCED, Action.TOKEN_ISSUED,
                Action.TOKEN_REFUSED, Action.GRANT_REVOKED);
        // 사람이 자기 계정을 고친 것 — 비밀번호·2단계 인증 설정과 같은 줄이다.
        rule(LOGIN, Action.NAME_CHANGED, Action.SECOND_FACTOR_DISABLED, Action.RECOVERY_CODES_REPLACED,
                Action.ACCOUNT_CHANGE_REFUSED);
        rule(READ, Action.CONTEXT_READ);
        // 밖의 client 가 Audit Log 를 읽거나 내려받은 것 — 대화가 들지 않는 읽기라 남긴다. 거절은 막힌 줄로 늘 보인다.
        rule(READ, Action.AUDIT_LOG_READ, Action.AUDIT_LOG_READ_REFUSED);
        rule(OTHER, Action.TOOL_CALL, Action.TOOL_RESULT, Action.MESSAGE_SHARED, Action.AUDIT_LOG_PURGE,
                Action.CONVERSATION_PURGE, Action.PERMISSION_REFUSED);
        // 사람이 자기 대화를 숨기거나 자기 말을 물린 것 — 아무것도 지우지 않는다. 공유와 같은 쪽이다.
        rule(OTHER, Action.SESSION_DELETED, Action.SESSION_FINISHED, Action.MESSAGES_RETRACTED);
        // 물은 일이 누구에게 가고 어떻게 끝났는지 — 답이 바꾸는 것은 그 쓰기의 줄에 따로 남는다.
        rule(OTHER, Action.ASK_MOVED);
        // 앱이 넘긴 파일을 사람이 승인해 자기 브라우저에 받았다 — 아무것도 바꾸지 않고, 그 내용을 읽은 도구 호출은 따로 남는다.
        rule(OTHER, Action.FILE_SAVED);
    }

    private static void rule(AuditKind kind, Action... actions) {
        for (Action a : actions) {
            RULES.put(a, kind);
        }
    }

    /** 기본 보기(바뀐 것·막힌 것)에서 접히는 종류 — 막힌 줄은 종류와 상관없이 보인다. */
    public boolean quiet() {
        return this == LOGIN || this == READ || this == OTHER;
    }

    public static AuditKind of(String verb) {
        for (Map.Entry<Action, AuditKind> e : RULES.entrySet()) {
            if (e.getKey().name().equals(verb)) {
                return e.getValue();
            }
        }
        return OTHER;
    }

    static boolean listed(Action action) {
        return RULES.containsKey(action);
    }

    /** 이 종류로 가르는 verb — {@link #OTHER} 는 표에 오른 것만이고 나머지 모든 verb 도 OTHER 다({@link #notOther()}). */
    static Set<String> verbsOf(AuditKind kind) {
        Set<String> out = new TreeSet<>();
        RULES.forEach((action, k) -> {
            if (k == kind) {
                out.add(action.name());
            }
        });
        return out;
    }

    /** OTHER 가 아닌 verb 전부 — OTHER 로 거르는 것은 이것들이 아닌 줄이다. */
    static Set<String> notOther() {
        Set<String> out = new TreeSet<>();
        RULES.forEach((action, k) -> {
            if (k != OTHER) {
                out.add(action.name());
            }
        });
        return out;
    }

    /** 기본 보기가 종류로 고르는 verb — 조용하지 않은 종류의 것. */
    static Set<String> changes() {
        Set<String> out = new TreeSet<>();
        RULES.forEach((action, k) -> {
            if (!k.quiet()) {
                out.add(action.name());
            }
        });
        return out;
    }
}
