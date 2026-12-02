package com.ecotvy.adapter.out.ai;

import com.ecotvy.application.dto.AIClassificationResponse;
import com.ecotvy.application.port.out.AIClassificationPort;
import com.ecotvy.application.service.ModelServerUrlPolicy;
import com.ecotvy.common.error.ErrorCode;
import com.ecotvy.common.exception.BusinessException;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

/**
 * FastAPI 분류 서버 호출.
 *
 * <ul>
 *   <li>시간 제한: 연결·응답 제한은 WebClientConfig, 시도당 전체 제한은 ai.model.timeout</li>
 *   <li>재시도: 연결 실패·시간 초과·502/503/504만 ai.model.retries회 (지수 백오프).
 *       분류 요청은 같은 이미지를 다시 보내도 결과가 같으므로(멱등) 재시도해도 안전하다.
 *       4xx는 다시 보내도 같으므로 재시도하지 않는다.</li>
 *   <li>오류 구분: 연결 불가·시간 초과·5xx → AI_SERVER_UNREACHABLE(503),
 *       4xx·응답 형식 오류 → AI_RESPONSE_INVALID(502). 예전에는 모두 RuntimeException → 500이었다.</li>
 *   <li>관리자가 등록한 모델 서버 주소는 요청 직전에 SSRF 정책을 한 번 더 검사한다 (DB의 옛 값·DNS 변경 대비).</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AIClassificationAdapter implements AIClassificationPort {

    private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(3);

    private final WebClient.Builder webClientBuilder;
    private final ModelServerUrlPolicy modelServerUrlPolicy;

    @Value("${ai.model.server.url:http://localhost:8000}")
    private String defaultServerUrl;

    @Value("${ai.model.timeout:1500}")
    private int timeoutMs;

    @Value("${ai.model.retries:2}")
    private int retries;

    @Value("${ai.model.retry-backoff:200ms}")
    private Duration retryBackoff;

    /**
     * 요청마다 절대 URL을 쓰는 단일 클라이언트.
     * (공유 WebClient.Builder에 baseUrl을 설정하면 빈 전체가 바뀌어 모델별 주소가 서로 섞일 수 있음)
     */
    private WebClient webClient;

    @PostConstruct
    void init() {
        this.webClient = webClientBuilder.clone().build();
    }

    @Override
    public AIClassificationResponse classify(byte[] imageBytes, String modelVersion, String serverUrl) {
        String baseUrl = resolveBaseUrl(serverUrl);

        // FastAPI /predict는 multipart/form-data의 "file" 필드(UploadFile)로 받으므로
        // filename이 포함된 파트로 전송해야 함 (filename이 없으면 422)
        MultipartBodyBuilder bodyBuilder = new MultipartBodyBuilder();
        bodyBuilder.part("file", new ByteArrayResource(imageBytes) {
            @Override
            public String getFilename() {
                return "image";
            }
        }).contentType(MediaType.APPLICATION_OCTET_STREAM);

        try {
            AIClassificationResponse response = webClient.post()
                    .uri(baseUrl + "/predict")
                    .header("X-Model-Version", modelVersion)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(BodyInserters.fromMultipartData(bodyBuilder.build()))
                    .retrieve()
                    .bodyToMono(AIClassificationResponse.class)
                    .timeout(Duration.ofMillis(timeoutMs))
                    .retryWhen(Retry.backoff(Math.max(0, retries), retryBackoff)
                            .filter(AIClassificationAdapter::isTransient)
                            .doBeforeRetry(s -> log.warn("Retrying AI request to {} (attempt {}): {}",
                                    baseUrl, s.totalRetries() + 2, s.failure().toString()))
                            .onRetryExhaustedThrow((spec, signal) -> signal.failure()))
                    .block();

            if (response == null) {
                throw new BusinessException(ErrorCode.AI_RESPONSE_INVALID);
            }
            return response;
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            Throwable cause = unwrap(e);
            if (isServerSide(cause)) {
                log.error("AI model server unreachable at {}: {}", baseUrl, cause.toString());
                throw new BusinessException(ErrorCode.AI_SERVER_UNREACHABLE, ErrorCode.AI_SERVER_UNREACHABLE.getMessage(), e);
            }
            log.error("AI model server returned an invalid response at {}: {}", baseUrl, cause.toString());
            throw new BusinessException(ErrorCode.AI_RESPONSE_INVALID, ErrorCode.AI_RESPONSE_INVALID.getMessage(), e);
        }
    }

    @Override
    public boolean isHealthy(String serverUrl) {
        String url;
        try {
            url = resolveBaseUrl(serverUrl) + "/health";
        } catch (BusinessException e) {
            return false;
        }
        try {
            webClient.get().uri(url)
                    .retrieve()
                    .toBodilessEntity()
                    .timeout(HEALTH_TIMEOUT)
                    .block();
            return true;
        } catch (Exception e) {
            log.warn("AI model server health check failed: {} ({})", url, e.getMessage());
            return false;
        }
    }

    /** null이면 설정의 기본 서버(운영자가 정한 값), 관리자가 등록한 주소면 SSRF 정책 재검사 */
    private String resolveBaseUrl(String serverUrl) {
        if (!StringUtils.hasText(serverUrl)) {
            return defaultServerUrl.replaceAll("/+$", "");
        }
        try {
            return modelServerUrlPolicy.validate(serverUrl);
        } catch (BusinessException e) {
            log.error("Blocked AI model server URL by SSRF policy: {} ({})", serverUrl, e.getMessage());
            throw new BusinessException(ErrorCode.AI_SERVER_UNREACHABLE);
        }
    }

    /** 다시 시도하면 성공할 수 있는 실패: 연결 실패·시간 초과·게이트웨이 계열 5xx */
    static boolean isTransient(Throwable t) {
        if (t instanceof TimeoutException || t instanceof WebClientRequestException) {
            return true;
        }
        if (t instanceof WebClientResponseException r) {
            int s = r.getStatusCode().value();
            return s == 502 || s == 503 || s == 504; // 500은 같은 입력에 같은 오류일 가능성이 높아 재시도하지 않음
        }
        return false;
    }

    /** 모델 서버 쪽 문제(→ 503): 재시도 대상 + 그 밖의 5xx */
    static boolean isServerSide(Throwable t) {
        return isTransient(t)
                || (t instanceof WebClientResponseException r && r.getStatusCode().is5xxServerError());
    }

    private static Throwable unwrap(Throwable e) {
        // block()은 체크 예외(TimeoutException 등)를 ReactiveException으로 감싸 던진다
        return reactor.core.Exceptions.unwrap(e);
    }
}
