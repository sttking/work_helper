/**
 * 기동 때 도는 데이터 이행 — changeset 이 아니라 Spring bean 이라 매 기동 불리고, 끝났는지는 각자 판정한다.
 *
 * <p>지울 때: 지원하는 가장 오래된 release line 이 이미 그 이행을 싣고 있으면, 그 이행과 그것만 읽는 옛 자리를
 * 함께 지운다. 그보다 먼저 지우면 그 line 에서 바로 올라오는 배포의 옛 값이 영영 옮겨지지 않는다.
 */
package com.daquv.quvi.migration.boot;
