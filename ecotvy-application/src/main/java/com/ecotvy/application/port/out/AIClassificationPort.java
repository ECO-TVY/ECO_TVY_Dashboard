package com.ecotvy.application.port.out;

import com.ecotvy.application.dto.AIClassificationResponse;

public interface AIClassificationPort {

    /**
     * @param serverUrl 분류를 요청할 모델 서버 주소. null이면 설정(ai.model.server.url)의 기본 서버
     * @throws com.ecotvy.common.exception.BusinessException AI_SERVER_UNREACHABLE —
     *         연결 실패·시간 초과·5xx가 재시도 후에도 계속될 때
     */
    AIClassificationResponse classify(byte[] imageBytes, String modelVersion, String serverUrl);

    /** 모델 서버의 GET {serverUrl}/health 가 2xx로 응답하는지 */
    boolean isHealthy(String serverUrl);
}
