package com.daquv.quvi.service.user;

/**
 * 지운 계정의 개인 데이터를 도메인마다 치우는 자리. 사용자 id 를 키로 행·text 조각·파일을 남기는 도메인은 이것을 구현한 bean 을
 * 둔다(AR-I16). 계정은 quring 이 지우고(AR-I30), 그 삭제가 이 정리를 부르게 하는 일은 #12673 이다 — 그때까지 부르는 곳이 없다.
 *
 * <p>계약: 한 transaction 안에서 한 번 불린다. 참여자끼리의 순서는 정하지 않는다 — 다른 참여자의 정리에 기대지 않는다. 지울 것이
 * 없으면 아무것도 하지 않는다.
 */
public interface UserDeletionParticipant {

    void purgeForUserDeletion(String userId);
}
