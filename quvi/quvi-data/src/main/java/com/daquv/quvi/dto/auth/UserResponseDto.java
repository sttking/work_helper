package com.daquv.quvi.dto.auth;

import com.daquv.quvi.entity.User;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserResponseDto {
    private String userId;
    private String userNm;
    /** Universe 를 아직 안 고른 사용자는 null. */
    private Long universeId;
    private String universeName;
    /** 아직 자기 비밀번호를 갖지 않은 계정(배포 설정에서 온 첫 System Admin 등). */
    private Boolean mustChangePassword;
    /** 아직 언어를 안 고른 사용자는 null — 화면은 배포 기본 언어를 쓴다. */
    private String uiLanguage;
    /** 이 사람에게 걸리는 화면 언어(고른 값, 없으면 배포 언어). 본인 행({@code /users/me})에만 싣는다. */
    private String appliedUiLanguage;
    /** 물은 로그인 세션이 더 새 로그인에 밀려 끝났는가. 본인 행({@code /users/me})에 그 로그인 세션을 실었을 때만 싣는다. */
    private Boolean loginSessionEnded;
    /** 아직 밝기를 안 고른 사용자는 null — 화면은 밝게 뜬다. */
    private String uiTheme;
    /** 붙은 역할과 출처. 비어 있으면 역할이 없는 사람(질문만 한다). */
    private List<RoleGrantDto> roles = List.of();
    /** 로그인 화면 없이 계정 이름 하나로 들어오는 문이 이 계정에 열려 있는가. */
    private Boolean linkEntry;
    /** 자동 UI 점검이 이 계정으로 들어오는 정도의 코드 — 0 꺼짐 · 1 읽기 전용 · 2 전체. */
    private Integer uiProbe;
    private LocalDateTime expiresAt;
    private LocalDateTime revokedAt;
    private String issueReason;
    /** 비밀번호가 마지막으로 바뀐 시각 — web_quvi 의 session 이 로그인 때 받은 값과 대조해, 다르면 그 session 을 끝낸다. */
    private LocalDateTime passwordChangedAt;
    /**
     * ACTIVE·EXPIRED·REVOKED. 회수가 만료보다 앞선다 — 회수된 계정은 만료를 풀어도 들어오지 못한다. 만료 시각과 겹쳐 보이지만
     * 지금 시각과의 비교를 화면에 맡기면 서버와 브라우저의 시계가 다른 배포에서 둘이 갈린다.
     */
    private String status;

    public UserResponseDto(User quviUser, Long universeId, String universeName, List<RoleGrantDto> roles) {
        this(quviUser, universeId, universeName);
        this.roles = roles == null ? List.of() : roles;
    }

    public UserResponseDto(User quviUser, Long universeId, String universeName) {
        this.userId = quviUser.getUserId();
        this.userNm = quviUser.getUserNm();
        this.universeId = universeId;
        this.universeName = universeName;
        this.mustChangePassword = quviUser.getMustChangePassword();
        this.uiLanguage = quviUser.getUiLanguage();
        this.uiTheme = quviUser.getUiTheme();
        this.expiresAt = quviUser.getExpiresAt();
        this.revokedAt = quviUser.getRevokedAt();
        this.issueReason = quviUser.getIssueReason();
        this.passwordChangedAt = quviUser.getPasswordChangedAt();
        LocalDateTime now = LocalDateTime.now();
        this.status = quviUser.isRevoked() ? "REVOKED" : quviUser.isExpiredAt(now) ? "EXPIRED" : "ACTIVE";
    }
}
