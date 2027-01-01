package com.daquv.quviagent.account;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import org.hibernate.annotations.DynamicUpdate;

import com.daquv.quviagent.support.BooleanIntegerConverter;

import com.daquv.quviagent.support.InsertedRow;
import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 계정 하나. {@code userId} 가 quring 의 사람 키다. {@code userPwd} 가 빈 글자면 비밀번호로 들어올 수 없는 계정(IdP 로만)이다.
 *
 * <p>불변식: 쓸 수 있는 계정은 묘비·회수·만료가 아닌 것이다({@link #isUsableAt}). 토큰을 찍는 모든 길이 이것을 본다.
 */
// quvi-data 도 이 행에 자기 칸을 쓴다 — 바뀐 칸만 갱신해 그쪽이 쓴 값을 덮지 않는다.
@DynamicUpdate
@Entity
@Table(name = "quvi_user")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class QuringUser extends InsertedRow<String> {

    static final String DELETED_NAME = "삭제된 계정";

    @Id
    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    @Column(name = "user_pwd", length = 4000)
    private String userPwd;

    @Column(name = "user_nm", length = 100, nullable = false)
    private String userNm;

    @Column(name = "llm_override", length = 4000)
    private String llmOverride;

    @Column(name = "universe_id")
    private Long universeId;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "must_change_password", nullable = false)
    private Boolean mustChangePassword;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @Column(name = "issue_reason", length = 1000)
    private String issueReason;

    @Column(name = "signup_code_id")
    private Long signupCodeId;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "link_entry_allowed", nullable = false)
    private Boolean linkEntryAllowed;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    // 0 꺼짐·1 읽기 전용·2 전체 — 화면 자동 점검 계정의 입구.
    @Column(name = "ui_probe_allowed", nullable = false)
    private Integer uiProbeAllowed;

    @Convert(converter = QuviDataWallClock.class)
    @Column(name = "password_changed_at")
    private LocalDateTime passwordChangedAt;

    @Builder
    QuringUser(String userId, String userPwd, String userNm, Long universeId, boolean mustChangePassword,
                 LocalDateTime expiresAt, String issueReason, Long signupCodeId) {
        this.userId = userId;
        this.userPwd = userPwd == null ? "" : userPwd;
        this.userNm = userNm;
        this.universeId = universeId;
        this.mustChangePassword = mustChangePassword;
        this.expiresAt = expiresAt;
        this.issueReason = issueReason;
        this.signupCodeId = signupCodeId;
        this.linkEntryAllowed = false;
        this.uiProbeAllowed = 0;
    }

    public boolean isUsableAt(LocalDateTime now) {
        return deletedAt == null && revokedAt == null && (expiresAt == null || expiresAt.isAfter(now));
    }

    public UiProbeMode uiProbe() {
        return UiProbeMode.ofCode(uiProbeAllowed);
    }

    void allowUiProbe(UiProbeMode mode) {
        this.uiProbeAllowed = mode.code();
    }

    public boolean hasPassword() {
        return userPwd != null && !userPwd.isEmpty();
    }

    /** 지금 비밀번호를 가리키는 표시 — 바뀌거나 재설정되면 달라진다. 바뀐 적이 없으면 빈 글자다. */
    String passwordMark() {
        return passwordChangedAt == null ? "" : passwordChangedAt.toString();
    }

    /** 사람이 고른 새 비밀번호 — 강제 변경 표시를 걷고 비밀번호 시각을 앞으로 민다. */
    void changePassword(String hash, LocalDateTime now) {
        this.userPwd = hash;
        this.mustChangePassword = false;
        this.passwordChangedAt = nextPasswordStamp(now);
    }

    /** 관리자가 정한 비밀번호 — 그 사람만 아는 값이 아니라 첫 로그인에서 바꾸게 한다. 시각을 밀어 옛 세션이 끝나게 한다. */
    void issuePassword(String hash, LocalDateTime now) {
        this.userPwd = hash;
        this.mustChangePassword = true;
        this.passwordChangedAt = nextPasswordStamp(now);
    }

    /** 비밀번호로는 들어올 수 없는 계정이 된다. 시각을 밀어 옛 세션이 끝나게 한다. */
    void dropPassword(LocalDateTime now) {
        this.userPwd = "";
        this.mustChangePassword = false;
        this.passwordChangedAt = nextPasswordStamp(now);
    }

    void rename(String name) {
        this.userNm = name;
    }

    /** 기본 Universe 를 고른다 — quvi-data 의 같은 칸이라 quvi-data 쪽 배정도 이것을 읽는다(PID-A1). */
    void chooseUniverse(Long universeId) {
        this.universeId = universeId;
    }

    void describeIssue(String reason) {
        this.issueReason = reason;
    }

    /** null 이면 만료를 걷는다. */
    void expireAt(LocalDateTime at) {
        this.expiresAt = at;
    }

    void revoke(LocalDateTime now) {
        this.revokedAt = now;
    }

    void restore() {
        this.revokedAt = null;
    }

    /** 묘비가 된다 — id 만 남아 다시 태어나지 못하게 막고, 그 사람의 값은 걷는다. */
    void markDeleted(LocalDateTime now) {
        this.deletedAt = now;
        if (this.revokedAt == null) {
            this.revokedAt = now;
        }
        this.userPwd = "";
        this.passwordChangedAt = nextPasswordStamp(now);
        this.userNm = DELETED_NAME;
        this.llmOverride = null;
        this.universeId = null;
        this.issueReason = null;
        this.signupCodeId = null;
        this.expiresAt = null;
        this.mustChangePassword = false;
        this.linkEntryAllowed = false;
        this.uiProbeAllowed = 0;
    }

    /** 같은 비밀번호를 더 강한 해시로 다시 쓴다 — 세션을 끊지 않으니 시각은 그대로다. */
    void rehashPassword(String hash) {
        this.userPwd = hash;
    }

    // 초 단위로 자르고 늘 앞으로만 간다 — 같은 초에 두 번 바꿔도 앞의 것과 다르다.
    private LocalDateTime nextPasswordStamp(LocalDateTime now) {
        LocalDateTime stamp = now.truncatedTo(ChronoUnit.SECONDS);
        if (passwordChangedAt != null && !stamp.isAfter(passwordChangedAt)) {
            stamp = passwordChangedAt.plusSeconds(1);
        }
        return stamp;
    }

    @Override
    public String getId() {
        return userId;
    }
}
