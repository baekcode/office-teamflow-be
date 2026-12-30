package com.teamflow.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import com.teamflow.TeamflowApplication;
import com.teamflow.support.TestJwt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** local·test가 아닌 프로필(prod)로 실제 기동해 JWT 비밀키 정책을 확인한다. */
class JwtSecretStartupIntegrationTest {

    /**
     * 비밀키가 비었거나 32바이트 미만이면 어떤 프로필(prod/local/test)에서도 기동이 실패하는지 확인한다.
     * 약한 키로 토큰을 서명하는 결함을 막고, 오류 메시지에 비밀값 자체가 노출되지 않는지도 본다.
     */
    @ParameterizedTest
    @CsvSource(textBlock = """
            prod,  ''
            prod,  '                                        '
            prod,  short-secret
            local, short-secret
            test,  0123456789012345678901234567890
            """)
    void startupFailsWithoutUsableSecret(String profile, String secret) {
        // 1) 실행·판정: 약한 비밀키로 기동을 시도하면 jwt.secret 관련 IllegalStateException으로 실패해야 한다
        assertThatThrownBy(() -> start(profile, "--teamflow.jwt.secret=" + secret).close())
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("teamflow.jwt.secret")
                // 2) 비밀 노출 확인: 오류 메시지에 비밀값이 들어 있지 않아야 한다(공백뿐인 값은 비교 의미가 없어 제외)
                .satisfies(e -> {
                    if (!secret.isBlank()) {
                        assertThat(e.getMessage()).doesNotContain(secret);
                    }
                });
    }

    /** prod에서 충분히 긴 비밀키를 주면 정상 기동하고, refresh 쿠키에 Secure가 붙는지 확인한다. HTTPS 밖으로 쿠키가 새는 결함을 막는다. */
    @Test
    void prodStartsWithConfiguredSecretAndSetsSecureCookie() throws Exception {
        try (ConfigurableApplicationContext context = start("prod", "--teamflow.jwt.secret=" + TestJwt.SECRET)) {
            // 1) 준비·실행: 기동된 서버의 실제 포트로 가입·로그인한다
            AuthApi api = new AuthApi(context.getEnvironment().getProperty("local.server.port", Integer.class));
            AuthApi.Response login = api.signupAndLogin(AuthApi.newEmail());


            // 2) 판정: prod에서는 refresh 쿠키에 Secure가 붙는다
            assertThat(login.setCookie()).contains("; Secure").contains("HttpOnly").contains("SameSite=Strict");
        }
    }

    /** 지정 프로필로 서버를 실제 기동한다. 공유 테스트 컨텍스트와 분리하려고 별도 포트·별도 H2 메모리 DB를 쓴다. */
    private static ConfigurableApplicationContext start(String profile, String... extra) {
        // 1) 인자 구성: 임의 포트와 별도 H2 메모리 DB를 써서 공유 테스트 컨텍스트(다른 DB 포함)를 건드리지 않는다
        List<String> args = new ArrayList<>(List.of(
                "--server.port=0",
                "--teamflow.allowed-origins=http://localhost:5173",
                "--spring.datasource.url=jdbc:h2:mem:secret-startup",
                "--spring.datasource.username=sa",
                "--spring.datasource.password=",
                "--spring.jpa.hibernate.ddl-auto=create-drop",
                "--spring.h2.console.enabled=false"));
        args.addAll(List.of(extra));

        // 2) 기동: 지정한 프로필로 실제 애플리케이션을 올린다
        return new SpringApplicationBuilder(TeamflowApplication.class)
                .profiles(profile)
                .run(args.toArray(String[]::new));
    }
}
