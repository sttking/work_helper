package com.daquv.quvi.dto.eval;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Set;

@Getter
@Setter
@NoArgsConstructor
public class EvalCaseBulkDeleteRequest {
    private Set<Integer> ids;
}
