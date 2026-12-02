package com.ecotvy.application.port.out;

import java.time.Duration;

/**
 * 시간 창(window) 단위 카운터 — 요청 횟수 제한, 로그인 실패 횟수 등에 사용.
 *
 * 저장소(Redis)에 연결할 수 없으면 구현체는 예외 대신 0을 돌려준다(fail-open).
 * 카운터 장애로 로그인·업로드 등 서비스 전체가 멈추지 않게 하기 위함이며,
 * 이 경우 제한이 일시적으로 꺼진다는 점을 감안해야 한다 (구현체가 경고 로그를 남김).
 */
public interface CounterPort {

    /**
     * 1 증가시키고 증가 후 값을 반환한다.
     * 키가 새로 생길 때(첫 증가)만 만료 시간을 window로 설정한다 — 고정 창(fixed window).
     */
    long increment(String key, Duration window);

    /** 현재 값 (없으면 0) */
    long get(String key);

    /** 남은 만료 시간 (없거나 알 수 없으면 Duration.ZERO) */
    Duration timeToLive(String key);

    void reset(String key);
}
