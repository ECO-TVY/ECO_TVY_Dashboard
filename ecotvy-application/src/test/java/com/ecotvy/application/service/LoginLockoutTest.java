package com.ecotvy.application.service;

import com.ecotvy.application.port.out.CounterPort;
import com.ecotvy.application.port.out.UserRepositoryPort;
import com.ecotvy.common.error.ErrorCode;
import com.ecotvy.common.exception.AuthenticationException;
import com.ecotvy.common.exception.BusinessException;
import com.ecotvy.domain.user.AuthProvider;
import com.ecotvy.domain.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 로그인 무차별 대입 방지: 계정 단위 연속 실패 잠금 */
class LoginLockoutTest {

    /** 메모리 카운터 (만료 없음) */
    static class FakeCounter implements CounterPort {
        final Map<String, Long> values = new HashMap<>();
        public long increment(String key, Duration window) { return values.merge(key, 1L, Long::sum); }
        public long get(String key) { return values.getOrDefault(key, 0L); }
        public Duration timeToLive(String key) { return values.containsKey(key) ? Duration.ofMinutes(15) : Duration.ZERO; }
        public void reset(String key) { values.remove(key); }
    }

    private final FakeCounter counter = new FakeCounter();
    private UserManagementService service;

    @BeforeEach
    void setUp() {
        UserRepositoryPort users = mock(UserRepositoryPort.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(anyString())).thenReturn("dummy-hash");
        when(encoder.matches("right", "hash")).thenReturn(true);
        User user = User.builder().id(1L).email("user@test.com").password("hash").nickname("u")
                .authProvider(AuthProvider.EMAIL).build();
        when(users.findByEmail("user@test.com")).thenReturn(Optional.of(user));
        when(users.findByEmail("USER@test.com")).thenReturn(Optional.of(user)); // MariaDB 기본 콜레이션은 대소문자 무시
        service = new UserManagementService(users, encoder, counter);
    }

    @Test
    void 다섯번_실패하면_맞는_비밀번호도_잠금시간_동안_거절() {
        for (int i = 1; i <= 4; i++) {
            assertThatThrownBy(() -> service.login("user@test.com", "wrong"))
                    .isInstanceOf(AuthenticationException.class);
        }
        // 5번째 실패 → 잠금 응답(429)
        assertThatThrownBy(() -> service.login("user@test.com", "wrong"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.TOO_MANY_ATTEMPTS);
        // 잠긴 동안은 맞는 비밀번호여도 거절 (비밀번호를 확인하지 않음)
        assertThatThrownBy(() -> service.login("user@test.com", "right"))
                .extracting("errorCode").isEqualTo(ErrorCode.TOO_MANY_ATTEMPTS);
    }

    @Test
    void 대소문자만_바꾼_이메일도_같은_계정으로_센다() {
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.login("user@test.com", "wrong"));
        }
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> service.login("USER@test.com", "wrong"));
        }
        assertThatThrownBy(() -> service.login("user@test.com", "right"))
                .extracting("errorCode").isEqualTo(ErrorCode.TOO_MANY_ATTEMPTS);
    }

    @Test
    void 성공하면_실패_횟수_초기화() {
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> service.login("user@test.com", "wrong"));
        }
        assertThat(service.login("user@test.com", "right").getId()).isEqualTo(1L);
        assertThat(counter.values).isEmpty();
        assertThatThrownBy(() -> service.login("user@test.com", "wrong"))
                .isInstanceOf(AuthenticationException.class); // 다시 1회째
    }

    @Test
    void 없는_계정도_같은_오류로_응답하고_횟수를_센다() {
        assertThatThrownBy(() -> service.login("nobody@test.com", "x"))
                .isInstanceOf(AuthenticationException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_CREDENTIALS);
        assertThat(counter.get(CacheKeys.loginFailures("nobody@test.com"))).isEqualTo(1);
    }
}
