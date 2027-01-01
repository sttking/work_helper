package com.daquv.quvi.service.auth;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.auth.LoginRequestDto;
import com.daquv.quvi.dto.auth.LoginResponseDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.fixture.UserFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — `AuthService.login` 전체 체인 (`PasswordEncoder.encode` → JPA save →
 *          `findByUserId` → `PasswordEncoder.matches`) 을 real H2 + real PasswordEncoder
 *          bean 으로 한 번 통과. unit `AuthServiceTest` 가 분기만 mock 으로 잡는 반면,
 *          이건 spring config (encoder bean) / repo mapping / encode↔matches contract 의
 *          묶음이 깨지면 잡힌다.
 */
public class AuthServiceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private UserRepository quviUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    public void setUp() {
        // Clear repository
        quviUserRepository.deleteAll();

        // Create a test user
        User user = User.builder()
                .userId("testuser")
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, "password123"))
                .userNm("Test User")
                .build();
        quviUserRepository.save(user);
    }

    @Test
    public void testLogin_Success() {
        // Given
        LoginRequestDto request = new LoginRequestDto();
        request.setUserId("testuser");
        request.setPassword("password123");

        // When
        LoginResponseDto response = authService.login(request);

        // Then
        assertThat(response).isNotNull();
        assertThat(response.getUser_id()).isEqualTo("testuser");
    }
}
