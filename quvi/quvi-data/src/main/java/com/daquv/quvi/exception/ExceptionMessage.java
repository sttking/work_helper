package com.daquv.quvi.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ExceptionMessage {

    NOT_AUTHENTICATED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호가 올바르지 않습니다."),
    LOGIN_PAUSED(HttpStatus.TOO_MANY_REQUESTS, "로그인 시도가 너무 많습니다. 잠시 후 다시 시도해 주세요."),
    // 410 — 403(사용 기한)·401(아이디·비밀번호)과 갈라 둔다. 앞단은 상태로 문장을 고르고, 사람은 SSO 로 가야 한다는 것을 안다.
    PASSWORD_LOGIN_OFF(HttpStatus.GONE, "이 배포는 비밀번호 로그인을 쓰지 않습니다 — SSO 로 로그인합니다."),
    INVALID_SECOND_FACTOR(HttpStatus.UNAUTHORIZED, "인증 코드가 올바르지 않습니다."),
    // 410 — 코드가 틀린 401 과 갈라 둔다. web 이 "처음부터 다시" 로 보낼지 "코드 다시 입력" 으로 보낼지 상태로 정한다.
    SECOND_FACTOR_TICKET_INVALID(HttpStatus.GONE, "2차 인증 단계가 만료되었거나 올바르지 않습니다. 처음부터 다시 로그인해 주세요."),
    SECOND_FACTOR_ALREADY_ENROLLED(HttpStatus.CONFLICT, "이미 2차 인증이 켜져 있습니다. 먼저 끄고 다시 등록해 주세요."),
    SECOND_FACTOR_NOT_PENDING(HttpStatus.CONFLICT, "등록 중인 2차 인증이 없습니다. 등록을 처음부터 다시 시작해 주세요."),
    SECOND_FACTOR_REQUIRED_BY_POLICY(HttpStatus.FORBIDDEN, "이 계정의 역할은 2차 인증이 필수라 끌 수 없습니다."),
    // 자기 해제는 현재 코드 없이 끄는 길이 된다 — 본인은 코드를 보이고 끄고, 기기를 잃었으면 다른 Access Admin 이나 배포 설정이 푼다.
    SELF_SECOND_FACTOR_RESET_NOT_ALLOWED(HttpStatus.BAD_REQUEST,
            "자기 자신의 2차 인증은 해제할 수 없습니다. 내 계정에서 현재 코드로 끄거나, 다른 Access Admin 에게 요청하세요."),
    NOT_AUTHORIZED(HttpStatus.FORBIDDEN, "해당 요청에 대한 권한이 없습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 입력값입니다."),
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값이 올바르지 않습니다."),
    // 428 — 요청이 틀린 것도 권한이 없는 것도 아니고, 먼저 할 일(목적 고르기)이 남았다. web 이 이 상태로 목적 창을 다시 연다.
    INQUIRY_PURPOSE_REQUIRED(HttpStatus.PRECONDITION_REQUIRED, "조회 목적을 고른 뒤에 질문할 수 있습니다."),
    DICTATION_UNAVAILABLE(HttpStatus.FORBIDDEN, "말로 입력을 쓸 수 없습니다."),
    DICTATION_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "녹음이 너무 깁니다. 더 짧게 나눠 녹음해 주세요."),
    SYSTEM_EXPIRED(HttpStatus.FORBIDDEN, "시스템이 사용 기한이 만료되었습니다. 다큐브에 문의 부탁드립니다."),
    // ReQuestion 대기 state 가 TTL 초과로 소멸했을 때.
    WAITING_EXPIRED(HttpStatus.GONE, "이전 대기 질문이 만료되었습니다. 다시 질문해 주세요."),
    // 404(지운 session)와 갈라 둔다 — 대화는 그대로 있고 읽히되, 이어 묻는 길만 닫혔다. 400 이 아닌 이유는 요청이 틀린 게 아니라
    // 그 사람이 선 자리가 바뀌었기 때문이다.
    SESSION_UNIVERSE_CHANGED(HttpStatus.CONFLICT,
            "이 대화를 시작한 뒤 사용 Universe 가 바뀌어 이어서 질문할 수 없습니다. 새 대화에서 다시 질문해 주세요."),
    INVALID_CHAT_MESSAGE_ROLE(HttpStatus.BAD_REQUEST, "발화의 역할은 USER, AGENT 중 하나여야 합니다."),

    PROMPT_NOT_FOUND(HttpStatus.INTERNAL_SERVER_ERROR, "필수 프롬프트가 등록되지 않았습니다. admin에서 프롬프트를 등록해주세요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 내부 오류가 발생했습니다."),
    EXTERNAL_SERVICE_ERROR(HttpStatus.BAD_GATEWAY, "외부 서비스 연결에 실패했습니다."),
    // DB Proxy 가 200 + success:false 로 돌려준 질의 실패. 전송/인프라 장애(EXTERNAL_SERVICE_ERROR)와
    // 갈라 둔다 — 502 로 묶으면 web_quvi 가 5xx upstream body 를 통째로 버려(그쪽 GlobalExceptionHandler)
    // 원인 문구가 화면에 닿지 못한다. 4xx 여야 그 redaction 을 타지 않는다.
    PROXY_QUERY_FAILED(HttpStatus.UNPROCESSABLE_ENTITY, "DB Proxy가 질의를 처리하지 못했습니다."),
    // DB 가 이 문장을 거부했다(문법·미존재 컬럼·타입). 서버 장애가 아니라 그 문장에 대한 DB 의 답이고,
    // SQL 편집기 사용자가 쿼리를 고칠 수 있는 유일한 단서다. PROXY_QUERY_FAILED 와 같은 이유로 4xx 다 —
    // 5xx 로 두면 web_quvi 가 upstream body 를 통째로 버려 원인이 화면에 닿지 못한다.
    SQL_EXECUTION_FAILED(HttpStatus.UNPROCESSABLE_ENTITY, "SQL 실행에 실패했습니다."),
    SQL_NOT_SELF_STANDING(HttpStatus.BAD_REQUEST, "이 SQL 은 대화 turn 안에서 불러 둔 데이터를 읽어, 저장해 두고 다시 실행할 수 없습니다."),
    // 제품이 짠 문장(표 미리보기·값 목록)을 DB 가 거부했다. 사람이 쓴 문장이 아니라 원문이 고칠 단서가 아니고, 그 사람이
    // 보지 못할 조건(Access Rule)까지 실을 수 있다 — 서버 사건으로 정해진 문구와 오류 ID 만 낸다(오류 로그에는 원문 대신 길이·SQLState).
    BROWSE_QUERY_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "표를 읽지 못했습니다."),
    // 제품이 짠 DROP 을 대상 DB 가 거부했거나 대상에 붙지 못했다 — 원문은 사람이 고칠 단서가 아니라 서버 사건이다.
    PIPELINE_OBJECT_DROP_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "Pipeline Object 를 지우지 못했습니다."),
    // 제품이 짠 이름 바꾸기를 대상 DB 가 거부했거나 대상에 붙지 못했다 — 위와 같은 서버 사건이다.
    PIPELINE_REVERT_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "Stream 을 되돌리지 못했습니다."),
    // preview 가 원천에 붙지 못했거나 driver·코드가 실패했다 — 거절이 아닌 서버 사건이다.
    PIPELINE_PREVIEW_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "원천에서 받지 못했습니다."),
    DUPLICATE_RESOURCE(HttpStatus.CONFLICT, "이미 존재하는 리소스입니다."),
    // DbSource 가 없는 것도, 붙는 데 실패한 것도 아니다 — 운영자가 이 DB Source 를 쓰지 말라고 내려둔
    // 상태다. 그 셋이 같은 코드로 나오면 운영자가 로그만 보고 원인을 가릴 수 없어 따로 둔다.
    DB_CONNECTION_INACTIVE(HttpStatus.CONFLICT,
            "비활성 상태인 DB Source 입니다. 관리자가 이 DB Source 를 다시 활성화해야 질의할 수 있습니다."),
    // DB 에 붙지 못했다(접속 timeout·인증 실패·pool 초기화 실패). SQL 을 고쳐서는 풀리지 않아 질의 agent 가
    // 재작성을 돌지 않고 멈추는 근거가 된다. HTTP status 는 이 code 를 들이기 전(INTERNAL_ERROR)과 같게 두어
    // REST 표면은 바뀌지 않는다.
    DB_CONNECTION_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "데이터베이스에 연결하지 못했습니다."),

    // Query Guard cycle 은 한 번에 하나만 돈다 — 기다렸다 다시 누르면 풀리는 거절이라 서버 사건(5xx)이 아니다.
    QUERY_GUARD_CYCLE_IN_PROGRESS(HttpStatus.CONFLICT, "다른 Query Guard 사이클이 진행 중입니다. 끝난 뒤 다시 시도해 주세요."),

    // 사용자 관리
    INVALID_ROLE(HttpStatus.BAD_REQUEST, "이 자리에 줄 수 없는 역할입니다."),
    INVALID_UI_LANGUAGE(HttpStatus.BAD_REQUEST, "화면 언어는 en, ko 중 하나여야 합니다."),
    INVALID_UI_THEME(HttpStatus.BAD_REQUEST, "화면 밝기는 WHITE, BLACK 중 하나여야 합니다."),
    // 비밀번호가 맞은 뒤에만 낸다 — 틀린 비밀번호에 이 답을 주면 계정의 상태를 묻는 창구가 된다. 423 으로 401(자격 증명)·
    // 403(시스템 만료)과 갈라 둔다: web 이 상태 코드 하나로 "관리자에게 문의" 를 고른다.
    ACCOUNT_UNAVAILABLE(HttpStatus.LOCKED, "사용 기간이 끝났거나 회수된 계정입니다. 관리자에게 문의해 주세요."),

    // 설정 관리
    INVALID_AGENT_TYPE(HttpStatus.BAD_REQUEST, "Agent 타입이 올바르지 않습니다."),
    SYSTEM_DEFAULT_IMMUTABLE(HttpStatus.BAD_REQUEST, "시스템 기본 Agent 는 수정/삭제할 수 없습니다."),

    // Eval Case 검증
    EMPTY_QUESTION(HttpStatus.BAD_REQUEST, "입력 질문이 비어있습니다."),
    EMPTY_GOLD_SQL(HttpStatus.BAD_REQUEST, "Gold SQL이 비어있습니다."),
    NO_VALID_EVAL_CASE(HttpStatus.BAD_REQUEST, "유효한 Eval Case 가 없습니다."),
    EVAL_CASE_FILE_INVALID(HttpStatus.BAD_REQUEST, "Eval Case 파일에 오류가 있습니다."),
    OUTCOME_TYPE_NOT_DECLARABLE(HttpStatus.BAD_REQUEST, "기대 종류로 선언할 수 없는 값입니다. (오류는 실제 결과 전용)"),
    INVALID_EXPECTED_CALL(HttpStatus.BAD_REQUEST, "Expected Call 선언이 올바르지 않습니다. 도구 이름은 필수이고, 인자 조건에는 조건(포함/금칙)과 키워드가 최소 1개 필요합니다."),
    DUPLICATE_EVAL_CASE(HttpStatus.CONFLICT, "이미 같은 질문의 Eval Case 가 있습니다. 기존 Eval Case 를 고치거나, 파일 반입이면 같은 질문 덮어쓰기를 켜세요."),
    AMBIGUOUS_DUPLICATE_EVAL_CASE(HttpStatus.CONFLICT, "같은 질문의 Eval Case 가 여러 개라 어느 것을 덮어쓸지 정할 수 없습니다. 하나만 남긴 뒤 다시 반입하세요."),
    VARIANT_CONTEXT_DIVERGED(HttpStatus.CONFLICT, "원래 질문과 같은 Semantic Table·Expression 을 받는 변형만 승인할 수 있습니다."),

    // version 가드
    MAIN_VERSION_NOT_WRITABLE(HttpStatus.CONFLICT, "main Version 은 직접 수정할 수 없습니다. Branch 를 생성하여 수정해 주세요."),
    PR_OPEN_VERSION_NOT_WRITABLE(HttpStatus.CONFLICT, "PR 검토 중인 Branch 는 수정할 수 없습니다. PR을 취소한 후 수정해 주세요."),
    CLOSED_VERSION_NOT_WRITABLE(HttpStatus.CONFLICT, "병합되었거나 닫힌 Version 은 수정할 수 없습니다. 지금 main 에서 Branch 를 새로 만들어 수정해 주세요."),
    ;

    private final HttpStatus httpStatus;
    private final String message;
}
