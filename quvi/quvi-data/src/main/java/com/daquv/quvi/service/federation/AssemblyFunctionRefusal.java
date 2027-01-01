package com.daquv.quvi.service.federation;

/** 조립 함수를 계산하지 않기로 한 판정 — 이유를 agent 에게 그대로 돌려준다. 문장은 실행하지 않는다. */
public class AssemblyFunctionRefusal extends RuntimeException {

    /** 호출을 읽을 수 없다 — 괄호·인자 이름·필수 인자. */
    public static final String INVALID_CALL = "assembly_function_invalid";
    /** 첫 인자가 이 질문에 보관된 결과가 아니다. */
    public static final String NOT_STORED = "assembly_function_not_stored";
    /** 인자 열이 일반 사용자에게 가려진 열이다. */
    public static final String MASKED_COLUMN = "assembly_function_masked_column";
    /** 계산이 전제를 못 채웠다(결측·0/1 아닌 결과·완전 분리·수렴 실패) — 메시지에 이유 코드가 붙는다. */
    public static final String DECLINED = "computation_declined";
    /** 조립 문장이 아닌 자리(적재 추출·보관본 없는 문장)에서 불렀다. */
    public static final String OUTSIDE_ASSEMBLY = "assembly_function_outside_assembly";

    private final String code;

    public AssemblyFunctionRefusal(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
