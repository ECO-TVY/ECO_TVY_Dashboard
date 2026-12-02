package com.ecotvy.infrastructure.security;

import com.ecotvy.application.port.out.CounterPort;
import com.ecotvy.common.error.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

/**
 * IP 단위 요청 횟수 제한 (고정 창, Redis 카운터 공유 → 서버 여러 대여도 같은 한도).
 *
 * <ul>
 *   <li>민감 경로(로그인·가입·비밀번호 재설정·사진 분류)는 경로별 한도</li>
 *   <li>그 밖의 모든 요청은 전역 한도</li>
 *   <li>한도를 넘으면 429 + Retry-After(초) + {"errorCode":"8000"}</li>
 *   <li>Redis 장애 시 제한 없이 통과(fail-open) — CounterPort 참고</li>
 * </ul>
 *
 * 클라이언트 IP는 request.getRemoteAddr()만 쓴다. X-Forwarded-For를 직접 읽으면 공격자가 헤더를 바꿔 한도를 우회하므로,
 * 리버스 프록시 뒤에서는 server.forward-headers-strategy=native(신뢰하는 프록시가 넣은 값만 반영)로 설정한다.
 *
 * 계정 단위 로그인 잠금(같은 이메일에 대한 분산 공격 대응)은 UserManagementService가 따로 한다.
 * SecurityConfig에서 직접 생성한다 (@Component로 등록하면 서블릿 필터로 중복 등록됨).
 */
@Slf4j
public class RateLimitFilter extends OncePerRequestFilter {

    /** 경로별 한도. 위에서부터 처음 맞는 규칙 하나만 적용 */
    record Rule(String name, String method, String path, int limit, Duration window) {
        boolean matches(String method, String path) {
            return this.method.equals(method) && this.path.equals(path);
        }
    }

    static final List<Rule> RULES = List.of(
            new Rule("login", "POST", "/api/users/login", 10, Duration.ofMinutes(1)),
            new Rule("register", "POST", "/api/users/register", 5, Duration.ofMinutes(10)),
            new Rule("pw-reset-req", "POST", "/api/users/password-reset/request", 5, Duration.ofMinutes(10)),
            new Rule("pw-reset-confirm", "POST", "/api/users/password-reset/confirm", 10, Duration.ofMinutes(10)),
            new Rule("classify", "POST", "/api/waste/classify", 20, Duration.ofMinutes(1))
    );

    private final CounterPort counterPort;
    private final SecurityErrorResponseWriter errorResponseWriter;
    private final boolean enabled;
    private final int globalPerMinute;

    public RateLimitFilter(CounterPort counterPort, SecurityErrorResponseWriter errorResponseWriter,
                           boolean enabled, int globalPerMinute) {
        this.counterPort = counterPort;
        this.errorResponseWriter = errorResponseWriter;
        this.enabled = enabled;
        this.globalPerMinute = globalPerMinute;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // CORS preflight·헬스 체크(로드밸런서가 자주 호출)는 세지 않음
        return !enabled || "OPTIONS".equals(request.getMethod()) || "/actuator/health".equals(normalize(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String ip = request.getRemoteAddr();
        String path = normalize(request);
        String method = request.getMethod();

        for (Rule rule : RULES) {
            if (rule.matches(method, path)) {
                if (exceeded("rl:" + rule.name() + ":" + ip, rule.limit(), rule.window(), response)) {
                    log.warn("Rate limit exceeded: rule={} ip={}", rule.name(), ip);
                    return;
                }
                break;
            }
        }
        if (exceeded("rl:global:" + ip, globalPerMinute, Duration.ofMinutes(1), response)) {
            log.warn("Rate limit exceeded: rule=global ip={}", ip);
            return;
        }
        chain.doFilter(request, response);
    }

    /** 1 증가 후 한도를 넘었으면 429를 쓰고 true */
    private boolean exceeded(String key, int limit, Duration window, HttpServletResponse response) throws IOException {
        long count = counterPort.increment(key, window);
        if (count <= limit) {
            return false;
        }
        Duration ttl = counterPort.timeToLive(key);
        long retryAfter = Math.max(1, ttl.isZero() ? window.toSeconds() : (ttl.toMillis() + 999) / 1000);
        response.setHeader("Retry-After", String.valueOf(retryAfter));
        errorResponseWriter.write(response, 429, ErrorCode.TOO_MANY_REQUESTS);
        return true;
    }

    /**
     * 경로 정규화: 컨텍스트 경로 제거, 연속 슬래시·끝 슬래시 제거.
     * ("/api/users//login", "/api/users/login/" 처럼 같은 핸들러로 갈 수 있는 변형으로 경로별 한도를 피하지 못하게.
     *  "../"·";"·인코딩된 슬래시는 그 전에 Spring Security의 StrictHttpFirewall이 400으로 거절한다)
     */
    static String normalize(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            uri = uri.substring(ctx.length());
        }
        uri = uri.replaceAll("/{2,}", "/");
        if (uri.length() > 1 && uri.endsWith("/")) {
            uri = uri.substring(0, uri.length() - 1);
        }
        return uri;
    }
}
