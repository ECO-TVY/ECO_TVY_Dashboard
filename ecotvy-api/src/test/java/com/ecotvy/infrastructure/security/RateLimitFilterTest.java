package com.ecotvy.infrastructure.security;

import com.ecotvy.application.port.out.CounterPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** IP 단위 요청 제한 */
class RateLimitFilterTest {

    static class FakeCounter implements CounterPort {
        final Map<String, Long> values = new HashMap<>();
        boolean down;
        public long increment(String key, Duration window) { return down ? 0 : values.merge(key, 1L, Long::sum); }
        public long get(String key) { return values.getOrDefault(key, 0L); }
        public Duration timeToLive(String key) { return Duration.ofSeconds(42); }
        public void reset(String key) { values.remove(key); }
    }

    private final FakeCounter counter = new FakeCounter();
    private final RateLimitFilter filter = new RateLimitFilter(
            counter, new SecurityErrorResponseWriter(new ObjectMapper()), true, 300);

    private MockHttpServletResponse send(String method, String uri, String ip) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        req.setRemoteAddr(ip);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res;
    }

    @Test
    void 로그인은_IP당_분당_10회_초과시_429와_Retry_After() throws Exception {
        for (int i = 0; i < 10; i++) {
            assertThat(send("POST", "/api/users/login", "1.2.3.4").getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse blocked = send("POST", "/api/users/login", "1.2.3.4");
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isEqualTo("42");
        assertThat(blocked.getContentAsString()).contains("\"errorCode\":\"8000\"");

        // 다른 IP는 영향 없음
        assertThat(send("POST", "/api/users/login", "5.6.7.8").getStatus()).isEqualTo(200);
    }

    @Test
    void 슬래시_변형으로_경로별_한도를_피할_수_없다() throws Exception {
        String[] variants = {"/api/users/login", "/api/users//login", "/api/users/login/", "//api/users/login"};
        for (int i = 0; i < 10; i++) {
            send("POST", variants[i % variants.length], "9.9.9.9");
        }
        assertThat(send("POST", "/api/users/login/", "9.9.9.9").getStatus()).isEqualTo(429);
    }

    @Test
    void 전역_한도() throws Exception {
        for (int i = 0; i < 300; i++) {
            send("GET", "/api/history", "2.2.2.2");
        }
        assertThat(send("GET", "/api/history", "2.2.2.2").getStatus()).isEqualTo(429);
    }

    @Test
    void X_Forwarded_For_위조로_우회할_수_없다() throws Exception {
        for (int i = 0; i < 10; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/users/login");
            req.setRemoteAddr("3.3.3.3");
            req.addHeader("X-Forwarded-For", "10.0.0." + i);
            filter.doFilter(req, new MockHttpServletResponse(), new MockFilterChain());
        }
        assertThat(send("POST", "/api/users/login", "3.3.3.3").getStatus()).isEqualTo(429);
    }

    @Test
    void 카운터_장애시_통과_preflight는_세지_않음() throws Exception {
        counter.down = true;
        for (int i = 0; i < 20; i++) {
            assertThat(send("POST", "/api/users/login", "4.4.4.4").getStatus()).isEqualTo(200);
        }
        counter.down = false;
        send("OPTIONS", "/api/users/login", "4.4.4.4");
        assertThat(counter.values).isEmpty();
    }
}
