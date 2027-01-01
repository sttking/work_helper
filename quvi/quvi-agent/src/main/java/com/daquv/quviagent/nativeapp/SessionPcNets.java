package com.daquv.quviagent.nativeapp;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which conversations have the PC 경유 네트워크 on. The switch belongs to the conversation, and the app it goes through is the
 * conversation maker's: only their default chat turns it on or off, and only their linked app opens what it asks for.
 */
@Component
public class SessionPcNets {

    private final QuringSessionPcNetRepository rows;
    private final NativeLinks links;
    private final EntityManager entityManager;

    SessionPcNets(QuringSessionPcNetRepository rows, NativeLinks links, EntityManager entityManager) {
        this.rows = rows;
        this.links = links;
        this.entityManager = entityManager;
    }

    public boolean isOn(String sessionId) {
        return rows.existsById(sessionId);
    }

    /** Whether the person's desktop app is linked now — a switch turned on while it is not waits for it. */
    public boolean appLinked(String ownerId) {
        return links.isLinkedAnywhere(ownerId);
    }

    /** [지금 모두 중지] — 이 사람이 만든 모든 대화의 스위치를 끈다. @return 켜져 있던 수 */
    @Transactional
    public int turnOffAll(String ownerId) {
        return entityManager.createQuery("DELETE FROM QuringSessionPcNet n WHERE n.sessionId IN "
                + "(SELECT s.sessionId FROM QuringSession s WHERE s.userId = :owner)").setParameter("owner", ownerId).executeUpdate();
    }

    @Transactional
    public void set(String sessionId, boolean on) {
        if (on) {
            if (!rows.existsById(sessionId)) {
                rows.save(new QuringSessionPcNet(sessionId, LocalDateTime.now(ZoneOffset.UTC)));
            }
        } else {
            rows.deleteById(sessionId);
        }
    }
}
