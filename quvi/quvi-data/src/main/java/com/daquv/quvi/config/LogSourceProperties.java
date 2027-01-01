package com.daquv.quvi.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * operator tool {@code getLog} 가 읽을 수 있는 로그 소스 registry.
 *
 * <p>멀티호스트 전제라 공유 파일시스템을 못 쓴다. 각 소스는 <b>열린 네트워크 방향</b>만 사용한다:
 * <ul>
 *   <li>{@code SELF} — 이 프로세스(quvi) 로그. in-process ring buffer 에서 읽음 (네트워크 불필요)</li>
 *   <li>{@code PUSH} — 상대(web_quvi)가 quvi-data 로 push. quvi-data 의 ring buffer 에서 읽음
 *       (quvi→web_quvi 는 방화벽 차단이라 pull 불가)</li>
 * </ul>
 *
 * <p>둘 다 quvi-data 프로세스 안의 ring 을 읽는다 — 어느 소스도 프로세스 밖으로 나가지 않는다.
 */
@ConfigurationProperties(prefix = "quvi.log-sources")
public record LogSourceProperties(
    @DefaultValue("5000") int ringCapacity,
    @DefaultValue("2000000") long ringMaxChars,
    @DefaultValue("") List<LogSourceEntry> sources
) {
    public enum Transport { SELF, PUSH }

    /**
     * @param name        LLM 이 지정하는 논리 이름
     * @param description 소스 목록 조회 시 노출되는 설명
     */
    public record LogSourceEntry(
        String name,
        Transport transport,
        String description
    ) {}
}
