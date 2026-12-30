package com.teamflow.global.security;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.teamflow.global.config.TeamflowProperties;
import com.teamflow.global.error.ErrorResponseWriter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.security.servlet.PathRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

/**
 * HTTP 보안 설정: 필터 체인, CORS, 비밀번호 인코더.
 * 세션 없이(stateless) Bearer JWT로 인증한다. CSRF는 끄고, 쿠키를 쓰는 refresh·logout은 RefreshOriginFilter로 Origin을 확인한다.
 */
@Configuration
public class SecurityConfig {

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();

    /**
     * H2 콘솔 전용 체인. spring.h2.console.enabled=true(local)일 때만 만들고, frame은 같은 origin만 허용한다.
     * 콘솔이 꺼진 프로필에서는 이 체인이 없으므로 해당 경로도 기본 체인을 따라 인증이 필요하다.
     */
    @Configuration
    @ConditionalOnProperty(name = "spring.h2.console.enabled", havingValue = "true")
    static class H2ConsoleSecurityConfig {

        /** H2 콘솔 경로만 담당하는 체인. 인증 없이 열고 iframe은 같은 origin만 허용한다. */
        @Bean
        @Order(1)
        public SecurityFilterChain h2ConsoleChain(HttpSecurity http) throws Exception {
            // 1) H2 콘솔 체인: 콘솔 자체 폼이 CSRF 토큰을 보내지 않으므로 이 경로만 CSRF를 끄고,
            //    콘솔이 iframe을 쓰므로 같은 origin frame만 허용한다. local 프로필에서만 이 체인이 생긴다
            return http.securityMatcher(PathRequest.toH2Console())
                    .csrf(AbstractHttpConfigurer::disable)
                    .headers(h -> h.frameOptions(f -> f.sameOrigin()))
                    .authorizeHttpRequests(a -> a.anyRequest().permitAll())
                    .build();
        }
    }

    /**
     * 나머지 모든 요청의 체인.
     * 인증 없이 여는 경로: 가입·로그인·refresh·logout, WebSocket 핸드셰이크(/ws, /ws-sockjs, 인증은 STOMP CONNECT에서 한다), /error. 그 밖은 Bearer JWT가 필요하다.
     */
    @Bean
    @Order(2)
    public SecurityFilterChain apiChain(HttpSecurity http, JwtDecoder jwtDecoder,
                                        TeamflowProperties teamflowProperties,
                                        ErrorResponseWriter errorWriter) throws Exception {
        JsonAuthenticationEntryPoint entryPoint = new JsonAuthenticationEntryPoint(errorWriter);
        JsonAccessDeniedHandler deniedHandler = new JsonAccessDeniedHandler(errorWriter);

        // 1) 무상태 설정: 서버 세션 없이 요청마다 JWT로만 인증한다.
        //    보안: 인증은 브라우저가 자동으로 붙이지 않는 Authorization 헤더라 CSRF 토큰이 필요 없다. 쿠키를 쓰는 refresh·logout은 RefreshOriginFilter가 Origin으로 막는다
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable);

        // 2) 경로 권한: RefreshOriginFilter는 CorsFilter보다 앞에 둬야 허용되지 않은 Origin에 빈 403 대신 FORBIDDEN_ORIGIN JSON을 보낼 수 있다
        http
                .addFilterBefore(new RefreshOriginFilter(Set.copyOf(teamflowProperties.allowedOrigins()), errorWriter),
                        CorsFilter.class)
                .authorizeHttpRequests(a -> a
                        .requestMatchers(PATHS.matcher(HttpMethod.POST, "/api/auth/signup"),
                                PATHS.matcher(HttpMethod.POST, "/api/auth/login"),
                                PATHS.matcher(HttpMethod.POST, "/api/auth/refresh"),
                                PATHS.matcher(HttpMethod.POST, "/api/auth/logout")).permitAll()
                        .requestMatchers(PATHS.matcher("/ws/**"), PATHS.matcher("/ws-sockjs/**")).permitAll()
                        .requestMatchers(PATHS.matcher("/error")).permitAll()
                        .anyRequest().authenticated());

        // 3) JWT 인증과 오류 응답: /api/auth/**에서는 Authorization 헤더를 무시해, 만료된 토큰이 붙은 refresh 요청이 401로 막히지 않게 한다.
        //    인증 실패·권한 부족은 JSON 오류 본문으로 응답한다
        http
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(new AuthEndpointAwareBearerTokenResolver())
                        .jwt(j -> j.decoder(jwtDecoder))
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(deniedHandler))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(deniedHandler));
        return http.build();
    }

    /** CORS 설정. 허용 origin은 teamflow.allowed-origins만, 쿠키(refresh)를 보내야 하므로 allowCredentials=true다. */
    @Bean
    public CorsConfigurationSource corsConfigurationSource(TeamflowProperties properties) {
        // 1) CORS 규칙: 보안상 허용 origin은 설정 값만 쓰고(* 금지), refresh 쿠키를 보내야 하므로 자격 증명을 허용한다.
        //    허용 헤더는 필요한 것만 열고, preflight 결과는 1시간 캐시한다.
        //    Retry-After는 노출 헤더로 열어야 다른 origin의 프론트 JS가 503 응답에서 재시도 대기 시간을 읽을 수 있다
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(properties.allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Client-Request-Id"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);
        config.setExposedHeaders(List.of(HttpHeaders.RETRY_AFTER));

        // 2) 등록: 모든 경로에 같은 규칙을 적용한다
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /**
     * 새 해시는 PBKDF2(Spring Security 5.8 기본 파라미터)로 만든다. BCrypt는 72바이트를 넘는 비밀번호를 거부하는데,
     * 계약상 비밀번호는 최대 64"자"라 한글 등 멀티바이트 문자가 섞이면 72바이트를 넘을 수 있다.
     * 저장 형식은 {id}hash라서 나중에 알고리즘을 바꿔도 기존 해시를 검증할 수 있다.
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        // 1) 비밀번호 인코더: 새 해시는 PBKDF2로 만든다(BCrypt는 72바이트 넘는 비밀번호를 잘라 버린다).
        //    접두어({id})로 알고리즘을 고르므로 나중에 bcrypt 해시가 섞여도 검증할 수 있다
        String encodingId = "pbkdf2@SpringSecurity_v5_8";
        Map<String, PasswordEncoder> encoders = Map.of(
                encodingId, Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8(),
                "bcrypt", new BCryptPasswordEncoder());
        return new DelegatingPasswordEncoder(encodingId, encoders);
    }
}
