package com.daquv.quvi.dto.dbbrowse;

import java.util.List;

/**
 * 한 컬럼의 Code Mapping — 코드명과 그 이름이 가리키는 코드값.
 *
 * @param truncated 상한에 걸려 잘렸는지. 참이면 화면이 앞글자를 더 받아 다시 묻는다.
 */
public record CompletionCodesDto(String column, List<Code> codes, boolean truncated) {

    /** 이름 하나가 코드 여럿을 가리킬 수 있다(같은 이름으로 수집된 값). */
    public record Code(String name, List<String> values) {
    }
}
