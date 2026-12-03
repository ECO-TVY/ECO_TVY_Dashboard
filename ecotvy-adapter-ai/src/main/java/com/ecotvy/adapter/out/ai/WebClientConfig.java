package com.ecotvy.adapter.out.ai;

import io.netty.channel.ChannelOption;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

import java.time.Duration;

/**
 * AI 모델 서버용 HTTP 클라이언트.
 *
 * 예전에는 WebClient.builder() 기본값(연결 시간 제한 30초, 응답 시간 제한 없음)이라
 * 모델 서버가 멈추면 요청 스레드가 오래 묶였다. 연결·응답 시간 제한과 커넥션 풀 상한을 둔다.
 * 리다이렉트는 따라가지 않는다(Reactor Netty 기본값) — 허용된 모델 서버가 내부 주소로 돌려보내는 SSRF 우회 방지.
 */
@Configuration
public class WebClientConfig {

    @Bean
    public WebClient.Builder webClientBuilder(
            @Value("${ai.model.connect-timeout:1s}") Duration connectTimeout,
            @Value("${ai.model.timeout:1500}") long responseTimeoutMs,
            @Value("${ai.model.max-connections:50}") int maxConnections) {

        ConnectionProvider pool = ConnectionProvider.builder("ai-model")
                .maxConnections(maxConnections)
                // 풀이 가득 차면 이 시간까지만 기다리고 실패 (요청이 무한정 쌓이지 않게)
                .pendingAcquireTimeout(Duration.ofSeconds(2))
                // 모델 서버·로드밸런서가 먼저 끊은 연결을 재사용해 실패하지 않도록
                .maxIdleTime(Duration.ofSeconds(20))
                .evictInBackground(Duration.ofSeconds(30))
                .build();

        HttpClient httpClient = HttpClient.create(pool)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) connectTimeout.toMillis())
                .responseTimeout(Duration.ofMillis(responseTimeoutMs))
                .followRedirect(false);

        return WebClient.builder().clientConnector(new ReactorClientHttpConnector(httpClient));
    }
}
