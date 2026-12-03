package com.ecotvy.application.service;

import com.ecotvy.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** AI 모델 서버 URL — SSRF 대상(클라우드 메타데이터 등) 차단 */
class ModelServerUrlPolicyTest {

    private final ModelServerUrlPolicy policy = new ModelServerUrlPolicy(List.of());

    @ParameterizedTest
    @ValueSource(strings = {
            "http://169.254.169.254/latest/meta-data",      // AWS/GCP/Azure 메타데이터
            "http://[::ffff:169.254.169.254]",              // IPv4-mapped IPv6로 우회
            "http://[fe80::1]:8000",                        // IPv6 링크 로컬
            "http://0.0.0.0:8000",                          // 와일드카드
            "http://metadata.google.internal",              // 메타데이터 호스트 이름
            "http://metadata.google.internal.",             // 끝 점으로 우회
            "http://100.100.100.200",                       // Alibaba 메타데이터
            "http://admin:pw@10.0.0.5:8000",                // 사용자 정보
            "http://10.0.0.5:8000?x=1",                     // 쿼리
            "ftp://10.0.0.5",                               // http(s) 아님
            "file:///etc/passwd",
            "gopher://127.0.0.1:6379/_FLUSHALL"
    })
    void 차단(String url) {
        assertThatThrownBy(() -> policy.validate(url)).isInstanceOf(BusinessException.class);
    }

    @Test
    void 루프백과_사설망_모델서버는_기본_허용_끝_슬래시_제거() {
        assertThat(policy.validate("http://localhost:8000/")).isEqualTo("http://localhost:8000");
        assertThat(policy.validate("http://10.0.1.20:8000/v2")).isEqualTo("http://10.0.1.20:8000/v2");
    }

    @Test
    void 허용목록이_있으면_목록의_호스트만() {
        ModelServerUrlPolicy strict = new ModelServerUrlPolicy(List.of("127.0.0.1", " LOCALHOST "));
        assertThat(strict.validate("http://localhost:8000")).isEqualTo("http://localhost:8000");
        assertThatThrownBy(() -> strict.validate("http://10.0.1.20:8000")).isInstanceOf(BusinessException.class);
    }
}
