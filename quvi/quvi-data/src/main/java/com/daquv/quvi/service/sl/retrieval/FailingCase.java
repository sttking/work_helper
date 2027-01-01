package com.daquv.quvi.service.sl.retrieval;

import java.util.List;

/**
 * 한 case 에서 expected 중 일부가 top-K 밖에 있을 때의 상세. 운영자가 어느 query 의
 * 어떤 expected 가 잡히지 않았는지 즉시 확인할 수 있도록 found/missing 을 분리 보고.
 */
public record FailingCase(String query,
                          List<ExpectedItem> missing,
                          List<ExpectedItem> found) {
    public FailingCase {
        missing = missing == null ? List.of() : List.copyOf(missing);
        found = found == null ? List.of() : List.copyOf(found);
    }
}
