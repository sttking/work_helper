package com.daquv.quvi.dto.sl;

import lombok.Data;

import java.util.List;

/** branch 변경 되돌리기 요청. entryKey 형식은 diff 의 entryKey 와 동일 (e.g. "column:t_orders.col1"). */
@Data
public class DiscardChangesRequest {
    private List<String> entryKeys;
}
