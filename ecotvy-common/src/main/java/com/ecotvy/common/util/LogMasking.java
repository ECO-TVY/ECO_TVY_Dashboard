package com.ecotvy.common.util;

/**
 * 로그에 개인정보를 그대로 남기지 않기 위한 마스킹 도구.
 * 예) example@gmail.com → ex*****@gmail.com
 */
public final class LogMasking {

    private LogMasking() {
    }

    /** 이메일 로컬 파트를 앞 2자만 남기고 가린다. 형식이 아니면 전체를 가린다. */
    public static String email(String email) {
        if (email == null || email.isBlank()) {
            return "(none)";
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        String local = email.substring(0, at);
        String visible = local.length() <= 2 ? local.substring(0, 1) : local.substring(0, 2);
        return visible + "*".repeat(Math.max(1, local.length() - visible.length())) + email.substring(at);
    }
}
