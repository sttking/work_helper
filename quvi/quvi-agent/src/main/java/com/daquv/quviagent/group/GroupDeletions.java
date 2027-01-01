package com.daquv.quviagent.group;

/**
 * Group 을 지울 때 그 Group 의 것을 함께 지우는 기능 — Group 삭제와 같은 트랜잭션에서 불린다. 참조 정리는 앱이 지고 DB 의 연쇄 삭제에
 * 기대지 않는다.
 */
public interface GroupDeletions {

    void groupDeleted(Long groupId);
}
