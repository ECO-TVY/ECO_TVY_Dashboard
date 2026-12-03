package com.ecotvy.application.service;

import com.ecotvy.application.dto.UserDto;
import com.ecotvy.application.dto.UserProfileUpdateRequest;
import com.ecotvy.application.port.in.UserManagementUseCase;
import com.ecotvy.application.port.out.CounterPort;
import com.ecotvy.application.port.out.UserRepositoryPort;
import com.ecotvy.common.error.ErrorCode;
import com.ecotvy.common.exception.AuthenticationException;
import com.ecotvy.common.exception.BusinessException;
import com.ecotvy.common.exception.ResourceNotFoundException;
import com.ecotvy.common.util.LogMasking;
import com.ecotvy.domain.user.AuthProvider;
import com.ecotvy.domain.user.User;
import com.ecotvy.domain.user.UserRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class UserManagementService implements UserManagementUseCase {

    private final UserRepositoryPort userRepositoryPort;
    private final PasswordEncoder passwordEncoder;
    private final CounterPort counterPort;

    /** 이 횟수만큼 연속 실패하면 잠금 (계정(이메일) 단위 — IP 단위 제한은 api 모듈의 RateLimitFilter) */
    @Value("${security.login.max-failures:5}")
    private int maxLoginFailures = 5;

    /** 첫 실패부터 이 시간 동안 실패를 세고, 한도에 닿으면 남은 시간 동안 잠금 */
    @Value("${security.login.lock-duration:15m}")
    private Duration loginLockDuration = Duration.ofMinutes(15);

    /** 없는 이메일에도 비밀번호 비교 시간을 똑같이 쓰기 위한 해시 (응답 시간으로 가입 여부를 알아내는 것 방지) */
    private volatile String dummyPasswordHash;

    @Override
    public UserDto registerUser(UserDto userDto) {
        validateRegistration(userDto);
        if (userRepositoryPort.existsByEmail(userDto.getEmail())) {
            throw new BusinessException(ErrorCode.USER_ALREADY_EXISTS);
        }

        User user = User.builder()
                .email(userDto.getEmail())
                .password(passwordEncoder.encode(userDto.getPassword()))
                .nickname(userDto.getNickname())
                .address(userDto.getAddress())
                .detailAddress(userDto.getDetailAddress())
                .latitude(userDto.getLatitude())
                .longitude(userDto.getLongitude())
                .authProvider(AuthProvider.EMAIL)
                .role(UserRole.USER)
                .build();

        User saved = userRepositoryPort.save(user);
        return toDto(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public UserDto login(String email, String password) {
        if (email == null || password == null) {
            throw new AuthenticationException(ErrorCode.INVALID_CREDENTIALS);
        }

        // 무차별 대입 방지: 같은 계정에 연속 실패가 한도에 닿으면 잠금 시간 동안 비밀번호를 확인하지 않고 거절 (429, 8001)
        String failKey = CacheKeys.loginFailures(email);
        if (counterPort.get(failKey) >= maxLoginFailures) {
            throw lockedException(failKey);
        }

        // 이메일 존재 여부가 드러나지 않도록 "없는 계정"과 "비밀번호 불일치"를 같은 에러·비슷한 응답 시간으로 처리
        User user = userRepositoryPort.findByEmail(email).orElse(null);
        boolean passwordOk;
        if (user == null || user.getPassword() == null) {
            passwordEncoder.matches(password, dummyHash());
            passwordOk = false;
        } else {
            passwordOk = passwordEncoder.matches(password, user.getPassword());
        }

        if (!passwordOk) {
            long failures = counterPort.increment(failKey, loginLockDuration);
            if (failures >= maxLoginFailures) {
                log.warn("Login locked after {} failures: {}", failures,
                        LogMasking.email(email));
                throw lockedException(failKey);
            }
            throw new AuthenticationException(ErrorCode.INVALID_CREDENTIALS);
        }
        if (!Boolean.TRUE.equals(user.getActive())) {
            throw new AuthenticationException(ErrorCode.FORBIDDEN, "비활성화된 계정입니다");
        }

        counterPort.reset(failKey);
        return toDto(user);
    }

    private BusinessException lockedException(String failKey) {
        long minutes = Math.max(1, (counterPort.timeToLive(failKey).toSeconds() + 59) / 60);
        return new BusinessException(ErrorCode.TOO_MANY_ATTEMPTS,
                "로그인 실패가 너무 많습니다. " + minutes + "분 후 다시 시도하거나 비밀번호를 재설정해 주세요");
    }

    private String dummyHash() {
        String h = dummyPasswordHash;
        if (h == null) {
            h = passwordEncoder.encode("dummy-password-for-timing");
            dummyPasswordHash = h;
        }
        return h;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDto getUserById(Long userId) {
        User user = userRepositoryPort.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        return toDto(user);
    }

    @Override
    public UserDto updateProfile(Long userId, UserProfileUpdateRequest request) {
        User user = userRepositoryPort.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        String nickname = request.getNickname() == null ? null : AccountRules.nickname(request.getNickname());
        validateCoordinates(request.getLatitude(), request.getLongitude());

        user.updateProfile(
                nickname,
                request.getAddress(),
                request.getDetailAddress()
        );
        // 주소와 좌표를 같은 트랜잭션에서 저장 → 주소만 바뀌고 좌표는 옛 값으로 남는 상태가 생기지 않음
        if (request.getLatitude() != null) {
            user.updateLocation(request.getLatitude(), request.getLongitude());
        }

        User saved = userRepositoryPort.save(user);
        return toDto(saved);
    }

    @Override
    public UserDto changePassword(Long userId, String currentPassword, String newPassword) {
        User user = userRepositoryPort.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        if (user.getPassword() == null) {
            // 소셜 로그인 등 비밀번호가 없는 계정
            throw new BusinessException(ErrorCode.OPERATION_NOT_ALLOWED, "비밀번호로 로그인하는 계정이 아닙니다");
        }
        // 401이 아닌 400: 프론트엔드가 401을 받으면 로그아웃시키므로, 입력 오류로 응답
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPassword())) {
            throw new BusinessException(ErrorCode.CURRENT_PASSWORD_MISMATCH);
        }
        AccountRules.password(newPassword);
        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            throw new BusinessException(ErrorCode.SAME_AS_CURRENT_PASSWORD);
        }
        user.changePassword(passwordEncoder.encode(newPassword));
        return toDto(userRepositoryPort.save(user));
    }

    @Override
    public void updateLocation(Long userId, Double latitude, Double longitude) {
        User user = userRepositoryPort.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        if (latitude == null || longitude == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE, "좌표가 올바르지 않습니다");
        }
        validateCoordinates(latitude, longitude);
        user.updateLocation(latitude, longitude);
        userRepositoryPort.save(user);
    }

    private void validateRegistration(UserDto dto) {
        AccountRules.email(dto.getEmail());
        AccountRules.password(dto.getPassword());
        AccountRules.nickname(dto.getNickname());
        // 일반 회원은 동네 배출 규정·근처 배출 장소 안내를 위해 주소·좌표 필수 (관리자 계정은 선택)
        if (isBlank(dto.getAddress())
                || dto.getLatitude() == null || dto.getLongitude() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        validateCoordinates(dto.getLatitude(), dto.getLongitude());
    }

    /** 위도·경도는 둘 다 있거나 둘 다 없어야 하고, 유효 범위 안이어야 한다 */
    static void validateCoordinates(Double latitude, Double longitude) {
        if (latitude == null && longitude == null) return;
        if (latitude == null || longitude == null
                || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180
                || latitude.isNaN() || longitude.isNaN()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE, "좌표가 올바르지 않습니다");
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private UserDto toDto(User user) {
        return UserDto.builder()
                .id(user.getId())
                .email(user.getEmail())
                .role(user.getRole())
                .mustChangePassword(user.requiresPasswordChange())
                .nickname(user.getNickname())
                .address(user.getAddress())
                .detailAddress(user.getDetailAddress())
                .latitude(user.getLatitude())
                .longitude(user.getLongitude())
                .level(user.getLevel())
                .totalClassifications(user.getTotalClassifications())
                .build();
    }
}

