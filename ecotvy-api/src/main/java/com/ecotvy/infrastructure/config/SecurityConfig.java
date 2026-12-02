package com.ecotvy.infrastructure.config;

import com.ecotvy.application.port.out.CounterPort;
import com.ecotvy.application.port.out.UserRepositoryPort;
import com.ecotvy.infrastructure.security.JwtAuthenticationFilter;
import com.ecotvy.infrastructure.security.JwtTokenProvider;
import com.ecotvy.infrastructure.security.RateLimitFilter;
import com.ecotvy.infrastructure.security.SecurityErrorResponseWriter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtTokenProvider jwtTokenProvider;
    private final SecurityErrorResponseWriter securityErrorResponseWriter;
    private final UserRepositoryPort userRepositoryPort;
    private final CounterPort counterPort;

    /**
     * API 응답용 CSP. JSON만 내려가므로 사실상 아무것도 허용하지 않고, Swagger UI(같은 출처의 JS·CSS)만 동작하게 둔다.
     * 프론트엔드(Vue) 페이지의 CSP는 그 페이지를 서빙하는 서버(Nginx 등)에서 설정해야 한다 — docs/SECURITY_REVIEW.md 참고.
     */
    static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
            + "img-src 'self' data:; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'";

    @Value("${security.rate-limit.enabled:true}")
    private boolean rateLimitEnabled;

    @Value("${security.rate-limit.global-per-minute:300}")
    private int globalPerMinute;

    /** true면 http 요청을 https로 리다이렉트 (TLS를 앞단 프록시가 처리하면 server.forward-headers-strategy=native 필요) */
    @Value("${security.require-https:false}")
    private boolean requireHttps;

    /** API 문서(Swagger) 공개 여부. 운영 기본값 false — 엔드포인트 목록·파라미터가 공격 지도가 됨 */
    @Value("${springdoc.api-docs.enabled:false}")
    private boolean apiDocsEnabled;

    /** 허용할 프론트엔드 Origin 목록 (쉼표 구분) */
    @Value("${cors.allowed-origins}")
    private List<String> allowedOrigins;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // Security 필터 체인 안에서 CORS를 처리해야 preflight(OPTIONS)가 인증 단계에서 401로 막히지 않음
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                // CSRF 비활성화 근거: 인증 정보를 쿠키가 아닌 Authorization 헤더로 보내므로 브라우저가 자동 첨부하지 않음
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers
                        // X-Content-Type-Options: nosniff, X-Frame-Options: DENY, Cache-Control: no-store는 Spring Security 기본값
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .permissionsPolicyHeader(p -> p.policy("camera=(), microphone=(), geolocation=(), payment=()"))
                        // HTTPS 요청에만 붙는다 (브라우저가 이후 1년간 http로 접속하지 않음)
                        .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31_536_000))
                )
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(HttpMethod.POST, "/api/users/register", "/api/users/login").permitAll()
                            // 비밀번호를 잊은 사용자용 (로그인 전)
                            .requestMatchers(HttpMethod.POST, "/api/users/password-reset/request", "/api/users/password-reset/confirm").permitAll()
                            .requestMatchers("/actuator/health").permitAll()
                            .requestMatchers("/error").permitAll();
                    if (apiDocsEnabled) {
                        auth.requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll();
                    }
                    auth.requestMatchers("/api/admin/**").hasRole("ADMIN")
                            // Jenkins Job 생성·삭제·빌드 실행 — 예전에는 로그인한 누구나 호출 가능했음(BFLA)
                            .requestMatchers("/jenkins/**").hasRole("ADMIN")
                            .anyRequest().authenticated();
                })
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(securityErrorResponseWriter)
                        .accessDeniedHandler(securityErrorResponseWriter)
                )
                // 요청 횟수 제한은 인증(JWT 검증·DB 조회)보다 먼저, CORS 다음 (429 응답에도 CORS 헤더가 붙어야 브라우저가 읽음)
                .addFilterBefore(new RateLimitFilter(counterPort, securityErrorResponseWriter, rateLimitEnabled, globalPerMinute),
                        LogoutFilter.class)
                .addFilterBefore(new JwtAuthenticationFilter(jwtTokenProvider, userRepositoryPort, securityErrorResponseWriter),
                        UsernamePasswordAuthenticationFilter.class);

        if (requireHttps) {
            http.redirectToHttps(Customizer.withDefaults());
        }

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(allowedOrigins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "X-Requested-With"));
        // 인증은 쿠키가 아닌 Authorization 헤더(Bearer)로 하므로 credentials 불필요
        config.setAllowCredentials(false);
        config.setMaxAge(3600L); // preflight 결과 1시간 캐시

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }
}
