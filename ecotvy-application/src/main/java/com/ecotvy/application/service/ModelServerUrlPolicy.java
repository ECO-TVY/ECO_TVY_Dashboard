package com.ecotvy.application.service;

import com.ecotvy.common.error.ErrorCode;
import com.ecotvy.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * AI 모델 서버 URL 검증 (SSRF 방어).
 *
 * 관리자가 등록한 URL로 백엔드 서버가 직접 요청을 보내므로, 관리자 계정이 탈취되면
 * 클라우드 메타데이터(169.254.169.254 → IAM 임시 자격 증명) 등 내부 자원을 읽는 통로가 될 수 있다.
 *
 * <ul>
 *   <li>항상 차단: 링크 로컬(169.254.0.0/16, fe80::/10 — 클라우드 메타데이터 포함), 0.0.0.0/::, 멀티캐스트,
 *       메타데이터 호스트 이름, 사용자 정보(user@host)·쿼리·프래그먼트가 붙은 URL</li>
 *   <li>허용 목록(ai.model.allowed-hosts): 지정하면 그 호스트만 허용 — 운영에서 권장.
 *       모델 서버는 보통 사설망/루프백에 있으므로 사설·루프백 IP 자체는 기본 차단하지 않는다.</li>
 *   <li>도메인은 DNS로 풀어 나온 <b>모든</b> IP를 검사한다.</li>
 * </ul>
 *
 * 한계: 검사 시점과 실제 연결 시점 사이에 DNS 응답을 바꾸는 DNS rebinding은 완전히 막지 못한다.
 * 그래서 AI 어댑터가 요청 직전에 한 번 더 검사하고, 운영에서는 허용 목록 + 네트워크 egress 제한(보안 그룹)을 함께 쓴다.
 */
@Component
public class ModelServerUrlPolicy {

    private static final Set<String> BLOCKED_HOSTNAMES = Set.of(
            "metadata", "metadata.google.internal", "metadata.goog", "instance-data", "instance-data.ec2.internal");

    private static final Pattern HOST_PATTERN = Pattern.compile("^[A-Za-z0-9.\\-\\[\\]:]+$");

    private final Set<String> allowedHosts;

    public ModelServerUrlPolicy(@Value("${ai.model.allowed-hosts:}") List<String> allowedHosts) {
        this.allowedHosts = allowedHosts == null ? Set.of() : allowedHosts.stream()
                .map(h -> h.trim().toLowerCase(Locale.ROOT))
                .filter(h -> !h.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * 형식·대상 검사 후 끝의 '/'를 지운 URL을 반환한다.
     *
     * @throws BusinessException INVALID_INPUT_VALUE (메시지에 이유)
     */
    public String validate(String raw) {
        if (raw == null || raw.isBlank()) {
            throw invalid("모델 서버 URL을 입력해 주세요");
        }
        String url = raw.trim().replaceAll("/+$", "");
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw invalid("모델 서버 URL은 http(s)://호스트[:포트][/경로] 형식이어야 합니다");
        }
        boolean httpScheme = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
        if (!httpScheme || uri.getHost() == null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getRawUserInfo() != null || url.length() > 255 || !HOST_PATTERN.matcher(uri.getHost()).matches()) {
            throw invalid("모델 서버 URL은 http(s)://호스트[:포트][/경로] 형식이어야 합니다");
        }

        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1); // "metadata.google.internal." 우회 방지
        }
        if (BLOCKED_HOSTNAMES.contains(host)) {
            throw invalid("허용되지 않은 호스트입니다");
        }
        if (!allowedHosts.isEmpty() && !allowedHosts.contains(host)) {
            throw invalid("허용 목록(ai.model.allowed-hosts)에 없는 호스트입니다");
        }

        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw invalid("호스트 이름을 찾을 수 없습니다: " + host);
        }
        for (InetAddress address : addresses) {
            if (isForbidden(address)) {
                throw invalid("내부 메타데이터·링크 로컬 주소로는 연결할 수 없습니다");
            }
        }
        return url;
    }

    /** 항상 막는 주소: 링크 로컬(메타데이터), 와일드카드, 멀티캐스트 (IPv4-mapped IPv6 포함) */
    static boolean isForbidden(InetAddress address) {
        InetAddress a = unwrapMapped(address);
        return a.isLinkLocalAddress() || a.isAnyLocalAddress() || a.isMulticastAddress()
                // 169.254.0.0/16은 isLinkLocalAddress로 잡히지만, 100.100.100.200(Alibaba) 같은 메타데이터 IP는 별도로
                || "100.100.100.200".equals(a.getHostAddress())
                // AWS IPv6 메타데이터 fd00:ec2::254
                || (a instanceof Inet6Address && a.getHostAddress().startsWith("fd00:ec2:"));
    }

    private static InetAddress unwrapMapped(InetAddress address) {
        if (address instanceof Inet6Address v6) {
            byte[] b = v6.getAddress();
            boolean mapped = true;
            for (int i = 0; i < 10; i++) mapped &= b[i] == 0;
            mapped &= (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF;
            if (mapped) {
                try {
                    return Inet4Address.getByAddress(new byte[]{b[12], b[13], b[14], b[15]});
                } catch (UnknownHostException ignored) {
                    // 4바이트 배열이므로 발생하지 않음
                }
            }
        }
        return address;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_INPUT_VALUE, message);
    }
}
