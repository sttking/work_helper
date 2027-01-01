package com.daquv.quvi.entity;

import com.daquv.quvi.entity.converter.BooleanIntegerConverter;
import org.hibernate.annotations.DynamicUpdate;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import jakarta.persistence.*;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

// quring 도 이 행을 쓴다 — 바뀐 칸만 갱신해, 그 사이 quring 이 세운 만료·회수를 읽어 둔 옛 값으로 되돌리지 않는다.
@DynamicUpdate
@Entity
@Table(name = "quvi_user")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User implements Serializable {

    // session 의 SecurityContext → Authentication → QuviUserDetails 가 이 엔티티를 물고
    // 있어, 직렬화가 안 되면 WAS 가 session 을 직렬화하는 형상에선 보안 컨텍스트가 session 저장소에 남지 않는다.
    // 도커(임베디드 톰캣·session 영속 off)는 그 경로를 안 타 드러나지 않는다.
    //
    // 로그인 session 의 신원은 이 엔티티가 아니라 SessionUser(id 뿐)다 — 비밀번호 hash 가 session 저장소에 쓰이지 않게.
    // ⚠️ 위 Authentication 경로로는 여전히 session 에 닿을 수 있어 Serializable 을 둔다. 필드가 값 타입뿐이라 성립한다 —
    // 연관관계를 추가하면 lazy 프록시가 session 그래프에 딸려 들어간다.
    private static final long serialVersionUID = 1L;

    /** 발급 사유의 글자 수 상한 — 컬럼은 VARCHAR(1000) 이고, 바이트로 재는 DBMS 에서 한글 3바이트로도 넘치지 않는 값이다. */
    public static final int ISSUE_REASON_MAX = 300;
    public static final int NAME_MAX = 100;
    // 이름 칸은 NOT NULL 이라 비우지 못한다 — 사람의 이름 대신 이 말을 넣는다.
    static final String DELETED_NAME = "삭제된 계정";

    @Id
    @Column(name = "user_id", length = 100)
    private String userId;

    @Column(name = "user_pwd", length = 100)
    private String userPwd;

    @Column(name = "user_nm", length = NAME_MAX, nullable = false)
    private String userNm;

    /** 저장된 개인 모델 조정(평면 JSON). 이 서버는 모델을 부르지 않아 읽는 쪽이 없다 — 값만 남고 계정 삭제가 비운다. */
    @Column(name = "llm_override", length = 4000)
    private String llmOverride;

    /**
     * Universe Admin 이 자기 turn 에 채운 Prospector 항목(JSON — ProspectorSettings.Overlay). 비어 있는 것이 정상이고, 채운 항목만
     * Universe 의 Prospector 기본값을 덮는다. 역할을 거둬도 남지만 읽히지 않는다.
     */
    @Column(name = "prospector_overlay", length = 4000)
    private String prospectorOverlay;

    /** 저장된 개인 기본 Effort Preset. 읽는 쪽이 없다 — 값만 남고 계정 삭제가 비운다. */
    @Column(name = "effort_preset_default", length = 16)
    private String effortPresetDefault;

    /**
     * 이 사람이 서는 Universe. 비어 있는 것이 상태다 — 아직 Universe 를 고르지 않았다는 뜻이고, 그때는
     * 배포 기본 Universe 가 대신 선다. 실패가 아니다.
     */
    @Column(name = "universe_id")
    private Long universeId;

    /**
     * 아직 자기 비밀번호를 갖지 않은 계정 — 지금 걸린 값을 <b>본인 아닌 누군가도 안다</b>는 뜻이다.
     * 배포 설정에서 온 첫 System Admin, 운영자가 발급한 새 계정, 운영자가 초기화해 준 비밀번호
     * 셋이 여기 선다. 스스로 바꾸면 내려간다 — 계정을 나중에 끄는 축이 아니다.
     *
     * <p>스스로 정한 비밀번호(self-signup)와 로컬 비밀번호가 없는 계정(외부 IdP)은 서지 않는다.
     */
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "must_change_password", nullable = false)
    private Boolean mustChangePassword = Boolean.FALSE;

    /** 이 사람이 고른 화면 언어. 비어 있으면 아직 안 골랐다는 뜻이고, 그때는 배포 기본 언어가 선다. */
    @Column(name = "ui_language", length = 10)
    private String uiLanguage;

    /** 이 사람이 고른 화면 밝기(WHITE·BLACK). 비어 있으면 아직 안 골랐다는 뜻이고, 그때는 밝은 화면이 선다. */
    @Column(name = "ui_theme", length = 10)
    private String uiTheme;

    /** 이 시각부터 어느 문으로도 들어오지 못한다. null 은 만료 없음이다. */
    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    /** null 은 "회수되지 않았다" 는 값이다. 회수는 계정을 지우지 않고 세우기만 해서, 복구하면 그대로 다시 쓴다. */
    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    /** 왜 이 계정을 냈나 — 운영자가 적는 기록이고 판정에 쓰이지 않는다. */
    @Column(name = "issue_reason", length = 1000)
    private String issueReason;

    /** 스스로 가입한 계정을 들인 Signup Code — 새어 나간 코드로 들어온 계정을 나중에 찾는 근거다. 그 밖의 계정은 null. */
    @Column(name = "signup_code_id")
    private Long signupCodeId;

    /** 로그인 화면 없이 계정 이름 하나로 들어오는 문을 이 계정에 열었는가. */
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "link_entry_allowed", nullable = false)
    private Boolean linkEntryAllowed = Boolean.FALSE;

    /** 자동 UI 점검이 이 계정으로 들어오는 정도 — {@link UiProbeMode} 의 코드. 비어 있거나 모르는 값은 꺼짐으로 읽는다. */
    @Column(name = "ui_probe_allowed", nullable = false)
    private Integer uiProbeAllowed = UiProbeMode.OFF.code();

    /**
     * 지운 시각 — 서면 끝난 계정이다. 회수·만료와 달리 되돌리는 길이 없고, 행은 로그인 id 를 막는 묘비로만 남는다.
     *
     * <p>계약: 살아 있는 계정을 찾는 자리는 {@code UserRepository#findLive} 계열로 이 행을 거른다.
     */
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    /**
     * 비밀번호가 마지막으로 바뀐 시각 — 그 전에 선 session 은 이 값을 다르게 쥐고 있어 거절된다. 행이 생길 때도 선다. null 은 이 칸이
     * 생기기 전에 있던 계정이 그 뒤로 바꾼 적이 없다는 뜻이다.
     *
     * <p>함정: 새 행을 null 로 두지 말 것 — 지운 계정의 id 를 풀고 같은 id 로 새 계정을 만들면, 지운 계정 때 선 session 의 null 이 새 행의
     * null 과 같아 그 session 이 새 계정으로 선다.
     *
     * <p>함정: 초 단위로 자른다 — session 은 이 값을 같은지로 대조하는데, 초 밑을 버리는 DBMS 에서 저장 전 값과 다시 읽은 값이
     * 갈리면 방금 바꾼 사람의 session 이 끊긴다.
     */
    @Column(name = "password_changed_at")
    private LocalDateTime passwordChangedAt;

    @Builder
    public User(String userId, String userPwd, String userNm, Boolean mustChangePassword) {
        this.userId = userId;
        this.userPwd = userPwd == null ? "" : userPwd;
        this.userNm = userNm;
        this.mustChangePassword = mustChangePassword != null && mustChangePassword;
        this.passwordChangedAt = nextPasswordStamp();
    }

    /** 행 없이 id 만 남아 있던 옛 묘비를 행으로 세울 때 쓴다 — 지울 때와 같은 모습이다. */
    public static User tombstone(String userId, LocalDateTime deletedAt) {
        User user = new User(userId, "", DELETED_NAME, false);
        user.markDeleted(deletedAt);
        return user;
    }

    /**
     * 계정을 지운다 — 들어올 길(비밀번호)과 사람에 관한 칸을 비우고 시각을 세운다. 행은 id 를 막으려고 남는다.
     * 다른 table 의 개인 데이터는 호출자가 지운다.
     */
    public void markDeleted(LocalDateTime at) {
        this.deletedAt = at;
        // deleted_at 을 모르는 이전 버전(롤링 배포·롤백)은 회수 시각으로만 쓸 수 없는 계정을 가린다 — 같은 시각을 세워 둔다.
        if (this.revokedAt == null) {
            this.revokedAt = at;
        }
        this.userPwd = "";
        this.passwordChangedAt = nextPasswordStamp();
        this.userNm = DELETED_NAME;
        this.llmOverride = null;
        this.prospectorOverlay = null;
        this.effortPresetDefault = null;
        this.universeId = null;
        this.issueReason = null;
        this.signupCodeId = null;
        this.expiresAt = null;
        this.uiLanguage = null;
        this.uiTheme = null;
        this.mustChangePassword = Boolean.FALSE;
        this.linkEntryAllowed = Boolean.FALSE;
        this.uiProbeAllowed = UiProbeMode.OFF.code();
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    /** null 이면 항목 없음(기본값을 따름)으로 돌아간다. */
    public void replaceProspectorOverlay(String json) {
        this.prospectorOverlay = json;
    }

    /** null 이면 기본 단계 없음으로 돌아간다. */
    public void chooseEffortPresetDefault(String effortPreset) {
        this.effortPresetDefault = effortPreset;
    }

    /** 이 사람을 그 Universe 에 세운다. null 이면 배정 없음으로 돌아간다. */
    public void assignUniverse(Long universeId) {
        this.universeId = universeId;
    }

    @PostLoad
    private void applyNullDefaults() {
        if (this.userPwd == null) {
            this.userPwd = "";
        }
        if (this.mustChangePassword == null) {
            this.mustChangePassword = Boolean.FALSE;
        }
        if (this.linkEntryAllowed == null) {
            this.linkEntryAllowed = Boolean.FALSE;
        }
        if (this.uiProbeAllowed == null) {
            this.uiProbeAllowed = UiProbeMode.OFF.code();
        }
    }

    // 같은 초 안에 두 번 바뀌어도(만들자마자 초기화 등) 값이 갈려야 한다 — 같으면 그 사이에 선 session 이 바뀐 뒤에도 선다.
    private LocalDateTime nextPasswordStamp() {
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        return passwordChangedAt != null && !now.isAfter(passwordChangedAt) ? passwordChangedAt.plusSeconds(1) : now;
    }

    public void chooseUiLanguage(String uiLanguage) {
        this.uiLanguage = uiLanguage;
    }

    public void chooseUiTheme(String uiTheme) {
        this.uiTheme = uiTheme;
    }

    /**
     * 지금 들어올 수 있는 계정인가 — 지우지도 회수하지도 않았고 만료 시각 전이다.
     *
     * <p>계약: 사람을 들이는 모든 문이 계정을 찾은 <b>뒤</b> 이것을 잰다. 찾지 못한 것과 같은 길로 보내면 미등록 id 를
     * 가상 사용자로 세우는 문이 회수된 계정을 역할 없는 사람으로 다시 들인다.
     */
    public boolean isUsableAt(LocalDateTime now) {
        return deletedAt == null && revokedAt == null && (expiresAt == null || expiresAt.isAfter(now));
    }

    public boolean isUsableNow() {
        return isUsableAt(LocalDateTime.now());
    }

    public boolean isExpiredAt(LocalDateTime now) {
        return expiresAt != null && !expiresAt.isAfter(now);
    }

    public boolean isRevoked() {
        return revokedAt != null;
    }

    /** 옛 text_store 에서 이 칸으로 한 번 옮기는 기동 이행만 쓴다 — 허락과 가입의 기록은 quring 의 일이다. */
    public void adoptFormerLinkEntry() {
        this.linkEntryAllowed = Boolean.TRUE;
    }

    /** {@link #adoptFormerLinkEntry} 와 같다. */
    public void adoptFormerSignupCode(Long signupCodeId) {
        this.signupCodeId = signupCodeId;
    }

    public boolean isLinkEntryAllowed() {
        return Boolean.TRUE.equals(linkEntryAllowed);
    }

    public UiProbeMode uiProbeMode() {
        return UiProbeMode.stored(uiProbeAllowed);
    }

}