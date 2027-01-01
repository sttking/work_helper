package com.daquv.quviagent.store;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 방의 말에 붙은 파일 한 줄. 바이트는 작업 공간의 저장소에 있다. 시각은 UTC 벽시계다. */
@Entity
@Table(name = "quring_room_file")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringRoomFile {

    @Id
    @Column(name = "file_id", length = 64, nullable = false)
    private String fileId;

    @Column(name = "session_id", length = 255, nullable = false)
    private String sessionId;

    // 이 파일을 실은 말. 올리고 아직 보내지 않았으면 null.
    @Column(name = "workflow_id", length = 64)
    private String workflowId;

    // 한 말 안에서의 차례.
    @Column(name = "file_seq")
    private Integer fileSeq;

    @Column(name = "uploaded_by", length = 255, nullable = false)
    private String uploadedBy;

    @Column(name = "file_nm", length = 255, nullable = false)
    private String fileName;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Builder
    QuringRoomFile(String fileId, String sessionId, String uploadedBy, String fileName, long sizeBytes,
                   LocalDateTime createdAt) {
        this.fileId = fileId;
        this.sessionId = sessionId;
        this.uploadedBy = uploadedBy;
        this.fileName = fileName;
        this.sizeBytes = sizeBytes;
        this.createdAt = createdAt;
    }
}
