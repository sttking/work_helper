package com.daquv.quviagent.remotedir;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.pccall.PcCallUses;

/**
 * 원격 서버 호출을 앱이 가져갈 때 다시 묻는 것 — 고객사 도메인은 quring 의 목록(RD-I29), 사내 박스는 reach 파일의 그 사람의 행과 두
 * 스위치(RD-I30). 도메인의 '대화 에이전트 허용'은 여기서 다시 묻지 않는다(q-play 의 relay 문도 묻지 않는다).
 */
@Component
class RemoteCallUses implements PcCallUses {

    static final String PERSON_OFF = "A box manager switched the internal boxes off for the speaker. Say so.";

    static String boxOff(String box) {
        return "Box " + box + " is switched off for the agent by a box manager. Say so.";
    }

    static String notTheirs(String server, String target) {
        return "This person may no longer use " + (RemoteCalls.FLEET.equals(server) ? "box " : "customer domain ") + target + ". Say so.";
    }

    static String notShippable(String domain) {
        return "Domain " + domain + " is not a customer domain this person may use with its agent switch on, so nothing is sent there.";
    }

    private final CustomerDomainAccess access;
    private final ReachFileReader reach;
    private final BoxSwitches boxes;

    RemoteCallUses(CustomerDomainAccess access, ReachFileReader reach, BoxSwitches boxes) {
        this.access = access;
        this.reach = reach;
        this.boxes = boxes;
    }

    @Override
    public boolean mayUse(String server, String target, String userId) {
        if (RemoteCalls.FLEET.equals(server)) {
            return reach.forPerson(userId).hosts().stream().anyMatch(r -> r.isInternalBox() && r.host().equals(target));
        }
        if (RemoteCalls.SHIP.equals(server)) {
            return access.usable(target, userId).isPresent();
        }
        return true;
    }

    @Override
    public String useEnded(String server, String target, String userId) {
        if (RemoteCalls.FLEET.equals(server)) {
            ReachFileReader.HostsAnswer theirs = reach.forPerson(userId);
            return !theirs.available() || theirs.hosts().stream().anyMatch(r -> r.isInternalBox() && r.host().equals(target))
                    ? null : notTheirs(server, target);
        }
        return RemoteCalls.SHIP.equals(server) && access.closed(target, userId) ? notTheirs(server, target) : null;
    }

    // 없는 도메인·쓸 수 없는 도메인·스위치가 꺼진 도메인을 한 말로 답한다 — 스위치가 꺼진 도메인에 대해서는 아무것도 말하지 않는다(RD-I28).
    @Override
    public String shipRefusal(String domain, String userId) {
        return access.usable(domain, userId).filter(u -> u.domain().agentEnabled()).isPresent() ? null : notShippable(domain);
    }

    // 사람의 스위치를 먼저 말한다(q-play 의 FleetService.refusal 과 같은 차례).
    @Override
    public String takeUpRefusal(String server, String target, String userId) {
        if (!RemoteCalls.FLEET.equals(server)) {
            return null;
        }
        if (!boxes.isOnFor(userId)) {
            return PERSON_OFF;
        }
        return boxes.isOn(target) ? null : boxOff(target);
    }
}
