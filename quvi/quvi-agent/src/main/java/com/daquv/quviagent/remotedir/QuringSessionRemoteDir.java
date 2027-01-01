package com.daquv.quviagent.remotedir;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

@Entity
@Table(name = "quring_session_remote_dir")
@IdClass(QuringSessionRemoteDir.Key.class)
public class QuringSessionRemoteDir {

    @Id
    @Column(name = "session_id", nullable = false, length = 255)
    private String sessionId;

    @Id
    @Column(name = "alias", nullable = false, length = 32)
    private String alias;

    @Column(name = "host", nullable = false, length = 255)
    private String host;

    @Column(name = "dir", nullable = false, length = 1024)
    private String dir;

    @Column(name = "attached_at", nullable = false)
    private LocalDateTime attachedAt;

    protected QuringSessionRemoteDir() {}

    public QuringSessionRemoteDir(String sessionId, String alias, String host, String dir, LocalDateTime attachedAt) {
        this.sessionId = sessionId;
        this.alias = alias;
        this.host = host;
        this.dir = dir;
        this.attachedAt = attachedAt;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getAlias() {
        return alias;
    }

    public String getHost() {
        return host;
    }

    public String getDir() {
        return dir;
    }

    public LocalDateTime getAttachedAt() {
        return attachedAt;
    }

    public static class Key implements Serializable {

        private String sessionId;
        private String alias;

        public Key() {}

        public Key(String sessionId, String alias) {
            this.sessionId = sessionId;
            this.alias = alias;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Key other)) {
                return false;
            }
            return Objects.equals(sessionId, other.sessionId) && Objects.equals(alias, other.alias);
        }

        @Override
        public int hashCode() {
            return Objects.hash(sessionId, alias);
        }
    }
}
