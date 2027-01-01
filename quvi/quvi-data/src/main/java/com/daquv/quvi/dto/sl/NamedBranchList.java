package com.daquv.quvi.dto.sl;

import com.daquv.quvi.dto.common.WithNames;
import com.daquv.quvi.entity.LayerVersion;

import java.util.List;

/** {@link BranchListResponse} 의 화면용 — 행마다 사람 이름이 붙는다. */
public record NamedBranchList(WithNames<LayerVersion> main, List<WithNames<LayerVersion>> branches) {
}
