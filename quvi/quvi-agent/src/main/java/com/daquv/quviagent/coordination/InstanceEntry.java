package com.daquv.quviagent.coordination;

/** 이 프로세스가 살아 있다고 적는 문 — 저장된 시각을 읽는 기준이 이 프로세스가 아는 것과 같을 때만 연다. */
@FunctionalInterface
public interface InstanceEntry {

    enum Answer {
        /** 행이 있어 새로 고쳤다. */
        REFRESHED,
        /** 행이 없어 적었다. */
        ADDED,
        /** 그 사이 다른 인스턴스가 저장된 시각을 옮겼다 — 이 프로세스는 더 돌면 안 된다. 아무것도 적지 않았다. */
        REFUSED
    }

    /** @param address 다른 인스턴스가 이 프로세스를 부르는 주소. 인스턴스가 하나면 null */
    Answer enter(String address);
}
