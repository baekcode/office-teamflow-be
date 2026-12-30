package com.teamflow.global.security;

import java.io.IOException;
import java.util.Set;

import com.teamflow.global.error.ErrorCode;
import com.teamflow.global.error.ErrorResponseWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 쿠키로 인증하는 /api/auth/refresh, /api/auth/logout의 CSRF 방어 보강.
 * Origin 헤더가 있으면 허용 origin인지 확인하고, 아니면 403 FORBIDDEN_ORIGIN을 보낸다.
 * CorsFilter보다 앞에 둬야 CORS 거부(본문 없는 403) 대신 계약된 JSON 오류가 나간다.
 */
public class RefreshOriginFilter extends OncePerRequestFilter {

    static final Set<String> PROTECTED_PATHS = Set.of("/api/auth/refresh", "/api/auth/logout");

    private final Set<String> allowedOrigins;
    private final ErrorResponseWriter writer;

    /** 허용 origin 목록과 JSON 작성기를 받는다. */
    public RefreshOriginFilter(Set<String> allowedOrigins, ErrorResponseWriter writer) {
        this.allowedOrigins = Set.copyOf(allowedOrigins);
        this.writer = writer;
    }

    /** POST /api/auth/refresh, /api/auth/logout만 검사하고 나머지 요청은 건너뛴다. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // 1) 대상 선택: 쿠키로 인증하는 POST refresh·logout만 검사하고 나머지 요청은 건너뛴다
        return !"POST".equalsIgnoreCase(request.getMethod())
                || !PROTECTED_PATHS.contains(pathWithinApplication(request));
    }

    /** Origin이 없으면(같은 출처 요청, curl 등) 통과시키고, 있는데 허용 목록에 없으면 403 FORBIDDEN_ORIGIN으로 끝낸다. */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        // 1) Origin 검사: 보안상 쿠키 기반 요청의 CSRF를 막기 위해, Origin이 있으면 허용 목록과 정확히 같아야 한다.
        //    Origin이 없는 요청(같은 출처 일부, 비브라우저)은 SameSite=Strict 쿠키에 맡긴다. 거부는 403 FORBIDDEN_ORIGIN JSON이다
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && !allowedOrigins.contains(origin)) {
            writer.write(response, ErrorCode.FORBIDDEN_ORIGIN);
            return;
        }

        // 2) 통과: 다음 필터로 넘긴다
        chain.doFilter(request, response);
    }

    /** 컨텍스트 경로를 뺀 요청 경로. */
    static String pathWithinApplication(HttpServletRequest request) {
        // 1) 경로 정규화: context path를 떼어 앱 기준 경로로 비교해야 배포 경로가 바뀌어도 검사가 빠지지 않는다
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        return (context != null && !context.isEmpty() && uri.startsWith(context))
                ? uri.substring(context.length()) : uri;
    }
}
