package com.daquv.quvi.agent.tool.settings;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 설정 카드 한 번의 바꿈 — 한 영역의 항목 하나.
 *
 * @param id     update·delete·enable·disable·approve·reject·reopen·restore·revert·replay·dropObject 가 가리키는 행 —
 *               설정 읽기 가 그 영역에서 돌려준 id. add·set 은 null, run·send·test 는 영역이 정한다. release 는 목록에 없는 것(삭제된 계정의 로그인 id)을 가리킨다
 * @param values 바꾸는 칸만. 비밀 칸은 값 대신 표식({@link #isSecretMarker}). 빈 map 일 수 있고 null 이 아니다
 */
public record SettingEdit(String op, String id, Map<String, Object> values) {

    public static final String SET = "set";
    public static final String ADD = "add";
    public static final String UPDATE = "update";
    public static final String DELETE = "delete";
    public static final String ENABLE = "enable";
    public static final String DISABLE = "disable";
    public static final String APPROVE = "approve";
    public static final String REJECT = "reject";
    /** 사람이 매긴 판정 하나를 그 행에 남긴다 — 행의 상태는 그대로다(자동으로 거른 문장이 맞게 걸렀는가). */
    public static final String MARK = "mark";
    /** 수확이 게이트에 건 문장마다 멈춘 자리를 장부에 남긴다 — 사람이 {@link #MARK} 하는 행이 여기서 생긴다. */
    public static final String RECORD_STOPS = "recordStops";
    /** 승인·거절한 행을 다시 기다리는 자리로 — 앞선 결정은 이력으로 남는다. */
    public static final String REOPEN = "reopen";
    /** 화면의 "지금 실행" — 그 영역의 일을 한 번 돌린다. */
    public static final String RUN = "run";
    /** 화면의 시험 발송 — 바깥에 실제로 한 번 보낸다(시험 메일, Webhook 시험 POST). 저장하는 것은 없다. */
    public static final String SEND = "send";
    /** 지난 판으로 되돌리기 — 그 판의 값으로 새 판을 세운다. 승인 단계가 있으면 요청이다. */
    public static final String RESTORE = "restore";
    /** 화면의 시험 버튼 — 저장하는 것이 없어 카드 없이 곧바로 돈다. 시험의 이름은 설정 카드 의 {@code test} 로 온다. */
    public static final String TEST = "test";
    /** 기록 한 건이 남긴 모습으로 그 항목을 되돌린다 — id 는 기록의 id 다. */
    public static final String REVERT = "revert";
    /** 지난 실행이 남긴 원본으로 다시 싣는다 — 원천에서 받지 않는다(Pipeline). id 는 그 Pipeline, 원본을 쓸 실행은 values 가 든다. */
    public static final String REPLAY = "replay";
    /** QUVI 가 대상 DB Source 에 만든 스키마·테이블 하나를 지운다 — id 는 그 Pipeline Object 다. */
    public static final String DROP_OBJECT = "dropObject";
    /** 카드가 들고 온 값({@link SettingPlan#carry}) — [적용] 의 호출에만 있고, agent 가 넘기면 거절된다. */
    public static final String CARD = "_card";
    public static final List<String> OPS = List.of(SET, ADD, UPDATE, DELETE, ENABLE, DISABLE, APPROVE, REJECT, MARK,
            RECORD_STOPS, REOPEN, RUN, SEND, RESTORE, TEST, REVERT, REPLAY, DROP_OBJECT);

    // 바꾼 칸 이름의 옛 값 → 지금 값. 이름을 바꾸기 전에 띄운 카드가 옛 이름으로 값을 들고 있다.
    private static final Map<String, String> FORMER_FIELDS = Map.of("pipelineTypes", "agentTypes");

    public SettingEdit {
        values = Collections.unmodifiableMap(currentFields(values));
    }

    /** 옛 칸 이름을 지금 이름으로 — 칸을 검사하기 전에 거친다. */
    public static Map<String, Object> currentFields(Map<String, Object> values) {
        Map<String, Object> current = new LinkedHashMap<>();
        if (values != null) {
            values.forEach((k, v) -> current.putIfAbsent(FORMER_FIELDS.getOrDefault(k, k), v));
        }
        return current;
    }

    public boolean has(String field) {
        return values.containsKey(field);
    }

    public Object value(String field) {
        return values.get(field);
    }

    /** @return 글자 값. 없거나 null 이면 null — 글자가 아니면 그 형의 문자열 */
    public String text(String field) {
        Object v = values.get(field);
        return v == null ? null : String.valueOf(v);
    }

    public static boolean isSecretMarker(Object value) {
        return value instanceof Map<?, ?> m && m.size() == 1 && Boolean.TRUE.equals(m.get("secret"));
    }
}
