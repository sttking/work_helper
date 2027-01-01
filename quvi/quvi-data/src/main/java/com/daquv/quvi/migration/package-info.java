/**
 * changeset 이 {@code <customChange class="…">} 로 부르는 이행 — 그 changeset 과 함께 배포마다 한 번 돈다.
 *
 * <p>⛔ <b>여기 class 는 옮기지도 이름을 바꾸지도 않는다.</b> 배포된 changeset 이 이 FQCN 을 적고 있어, 바뀌면
 * checksum 대조와 class 적재가 깨져 기동이 멈춘다. 기동 때 도는 이행은 {@code boot} 에 둔다.
 * {@code ArchitectureRulesTest} 가 잠근다.
 */
package com.daquv.quvi.migration;
