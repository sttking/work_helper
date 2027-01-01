package com.daquv.quvi.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@NoArgsConstructor
@AllArgsConstructor
@Data
public class LoginRequestDto {
    @NotBlank(message = "사용자 ID는 필수입니다.")
    @Size(max = 100, message = "사용자 ID가 너무 깁니다.")
    private String userId;
    @ToString.Exclude
    @NotBlank(message = "비밀번호는 필수입니다.")
    private String password;
}

