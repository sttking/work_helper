package com.daquv.quvi.service.sl.drift;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 감지가 남긴 것 — DB Source 마다 마지막 읽기와 Drift 표시. 한 바퀴가 통째로 다시 쓴다. */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class DriftWatchState {
    private LocalDateTime lastRunAt;
    /** key = universeSourceId. */
    private Map<Long, DriftRead> reads = new LinkedHashMap<>();
    private List<DriftFlag> flags = new ArrayList<>();
}
