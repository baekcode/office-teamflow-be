package com.teamflow.global.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** teamflow.auth.* 설정. */
@ConfigurationProperties(prefix = "teamflow.auth")
public record AuthProperties(boolean refreshCookieSecure) {
}
