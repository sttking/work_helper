package com.daquv.quvi.dto.codemapping;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SchedulePreviewDto {
    /** 저장이 받는 시점인가 — false 면 저장이 거부된다. */
    private boolean valid;
    /** 서버 시간대, 이른 것부터. {@code from} 을 주면 실제 회차, 아니면 지금 뒤에 cron 이 맞는 시각. */
    private List<LocalDateTime> upcoming;
}
