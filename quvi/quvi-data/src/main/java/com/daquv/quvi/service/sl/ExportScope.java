package com.daquv.quvi.service.sl;

/**
 * Export/Import 양식 scope.
 *
 * <p>SL 자원(semantic tables/expressions/joins)과
 * context 자원(prompts/tools/responseFormats)을 한 payload에 섞지 않기 위한 분리 축.
 * 둘은 말하는 것이 다르다 — 앞은 그 Universe 의 데이터가 무엇인지이고 뒤는 에이전트가 어떤 지시로
 * 도는지다. 섞이면 SL 을 옮기려던 import 가 받는 쪽의 지시까지 갈아 끼우고, 그 변경은 merge 와
 * 함께 그 Universe 의 모든 질문에 걸린다. 두 form으로 분리해 이 섞임을 차단한다.
 *
 * <p>{@link #ALL} 은 분리 이전의 풀 export/import 를 위한 하위호환 값이다 — 새 경로는
 * {@link #SL} / {@link #GLOBAL} 중 하나를 명시한다.
 *
 * <p>import 측은 scope에 해당하지 않는 payload 키를 (들어와 있어도) group 단위로 무시한다.
 */
public enum ExportScope {
    ALL,
    SL,
    GLOBAL;

    public boolean includesSl() {
        return this == ALL || this == SL;
    }

    public boolean includesGlobal() {
        return this == ALL || this == GLOBAL;
    }
}
