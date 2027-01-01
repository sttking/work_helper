package com.daquv.quvi.dto.eval;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class EvalCaseClassifyRequest {
    private Long universeId;
    private Long versionId;
    private ClassifyAxis axis;
}
