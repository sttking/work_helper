package com.daquv.quviagent.pccall;

/**
 * 사람이 quring 자신의 원격 서버 호출의 호스트를 지금 쓸 수 있는가 — 호출을 만들 때만이 아니라 앱이 호출을 읽고 가져가고 답할 때마다 다시
 * 묻는다(RD-I8). {@code server} 는 {@code ship}(고객사 도메인) 또는 {@code fleet}(사내 박스), {@code target} 은 그 도메인이나 박스다.
 */
public interface PcCallUses {

    /** 고객사 도메인은 quring 의 목록이 그 사람에게 열어 둔 것(RD-I29), 사내 박스는 reach 파일의 그 사람의 박스. */
    boolean mayUse(String server, String target, String userId);

    /**
     * 기다리는 호출을 닫을 까닭 — 그 사람이 그 호스트를 더는 쓸 수 없다. 대화에 그대로 알리는 말이다. 쓸 수 있거나, reach 파일이 지금 읽히지 않아
     * 알 수 없으면 null: 닫은 호출은 되살아나지 않으므로 모르는 것으로는 닫지 않는다.
     */
    String useEnded(String server, String target, String userId);

    /** 앱이 호출을 가져가지 못하는 까닭(스위치가 꺼졌다, RD-I30) — 대화에 그대로 알리는 말이다. 가져가도 되면 null. */
    String takeUpRefusal(String server, String target, String userId);

    /**
     * Why the person may not send a package to customer domain {@code domain} now — not one they may use (RD-I29), or its agent switch
     * is off (RD-I28); the creator reads it as the refusal. Null when they may. Asked when the call is made and when the app takes it up.
     */
    String shipRefusal(String domain, String userId);

    PcCallUses ALL = new PcCallUses() {
        @Override
        public boolean mayUse(String server, String target, String userId) {
            return true;
        }

        @Override
        public String useEnded(String server, String target, String userId) {
            return null;
        }

        @Override
        public String takeUpRefusal(String server, String target, String userId) {
            return null;
        }

        @Override
        public String shipRefusal(String domain, String userId) {
            return null;
        }
    };
}
