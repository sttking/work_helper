package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** ReadProspector area anomalyWatchRules view detections 의 filters. from·to 는 yyyy-MM-dd. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DetectionViewArgs(String from, String to, String user, String type, Integer size) {
}
