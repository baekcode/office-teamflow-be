package com.teamflow.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** docs/design.md "1단계 계약 > 동시성". 결과는 HTTP 응답과 DB 행으로 확인한다. */
class AuthConcurrencyIntegrationTest extends StompIntegrationTestSupport {

    /** 동시에 쏘는 요청 수. 서버 스레드·DB 커넥션 풀보다 충분히 커서 경합이 실제로 일어난다. */
    private static final int N = 20;

    /** 서버가 쓰는 같은 DB를 직접 조회해 HTTP 응답만으로는 안 보이는 상태(행 수, 살아 있는 토큰)를 확인한다. */
    @Autowired
    JdbcTemplate jdbc;

    /** 잠금 점유용 트랜잭션을 직접 열기 위해 쓴다. */
    @Autowired
    PlatformTransactionManager transactionManager;

    /**
     * 같은 이메일로 20건이 동시에 가입해도 정확히 1건만 201이고 나머지는 409이며 DB에 사용자 행이 하나뿐인지 확인한다.
     * "조회 후 저장" 사이의 경합으로 중복 계정이 생기거나 유니크 위반이 500으로 새는 결함을 막는다.
     * 순간적인 경합이라 5회 반복해 우연히 통과하는 경우를 줄인다.
     */
    @RepeatedTest(5)
    void concurrentSignupsWithSameEmailCreateExactlyOneUser() throws Exception {
        // 1) 준비·동시 실행: 20개 스레드가 래치로 동시에 출발해 같은 이메일(대소문자·공백 변형 포함)로 가입한다.
        //    각 요청은 자기 입력만 갖고, 경합 대상은 서버의 유니크 이메일 하나뿐이다
        AuthApi api = new AuthApi(port);
        String email = AuthApi.newEmail();
        List<AuthApi.Response> responses = startTogether(IntStream.range(0, N)
                .<Callable<AuthApi.Response>>mapToObj(i -> () -> api.signup(
                        i % 2 == 0 ? email : " " + email.toUpperCase(Locale.ROOT), AuthApi.PASSWORD, "n" + i))
                .toList());

        // 2) 판정: 응답은 201 정확히 1건 + 409(EMAIL_ALREADY_EXISTS) 나머지, DB에도 사용자 행이 하나뿐이어야 한다
        assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() == 409).hasSize(N - 1)
                .allSatisfy(r -> assertThat(r.code()).isEqualTo("EMAIL_ALREADY_EXISTS"));
        assertThat(jdbc.queryForObject("select count(*) from users where lower(email) = ?", Integer.class, email))
                .isEqualTo(1);
    }

    /**
     * 같은 refresh 쿠키로 20건이 동시에 갱신하면 정확히 1건만 200이고 나머지는 401이며,
     * 재사용 감지로 사용자의 살아 있는 토큰이 모두 폐기되는지 확인한다.
     * 한 토큰으로 새 토큰이 여러 개 발급되는(회전 경합) 결함을 막는다. 5회 반복.
     */
    @RepeatedTest(5)
    void concurrentRefreshWithSameCookieSucceedsOnceAndRevokesEverything() throws Exception {
        // 1) 준비·동시 실행: 로그인으로 얻은 refresh 쿠키 하나를 20개 스레드가 동시에 사용한다
        AuthApi api = new AuthApi(port);
        String email = AuthApi.newEmail();
        String cookie = api.signupAndLogin(email).refreshCookie();
        List<AuthApi.Response> responses = startTogether(IntStream.range(0, N)
                .<Callable<AuthApi.Response>>mapToObj(i -> () -> api.refresh(cookie))
                .toList());

        // 2) 응답 판정: 회전을 선점한 요청 1건만 200, 나머지는 401(INVALID_REFRESH_TOKEN)이다
        assertThat(responses).filteredOn(r -> r.status() == 200).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() == 401).hasSize(N - 1)
                .allSatisfy(r -> assertThat(r.code()).isEqualTo("INVALID_REFRESH_TOKEN"));

        // 3) 상태 판정: 진 요청은 재사용 감지로 처리되어 이긴 요청이 받은 새 토큰까지 폐기된다.
        //    DB의 살아 있는 토큰이 0이고, 이긴 쿠키로 다시 refresh하면 401인 것이 그 증거다
        assertThat(liveTokens(email)).isZero();
        String winner = responses.stream().filter(r -> r.status() == 200).findFirst().orElseThrow().refreshCookie();
        assertThat(api.refresh(winner).status()).isEqualTo(401);
    }

    /**
     * 결함 ③(logout×refresh 경합으로 로그아웃 후에도 토큰이 살아남음)을 막는지 확인한다.
     * logout이 204를 돌려준 뒤에는 그 세션 계열에 살아 있는 refresh 토큰이 하나도 없어야 한다.
     * 겹치는 순간이 좁아, 반복마다 40회 시도하고 logout 시작 시점을 0~3.9ms 사이로 어긋나게 해 모든 겹침 순서를 훑는다.
     * 판정: 40회 중 살아남은 토큰이 남은 횟수가 0이어야 한다. 결함이 있으면 10회 넘게 남는다(관측 13~22).
     */
    @RepeatedTest(5)
    void logoutRacingWithRefreshLeavesNoLiveToken() throws Exception {
        // 1) 준비: 사용자 한 명을 만들고, 로그아웃 뒤에도 토큰이 남은 시도 횟수(survived)를 센다
        AuthApi api = new AuthApi(port);
        String email = AuthApi.newEmail();
        api.signup(email, AuthApi.PASSWORD, "n");
        int survived = 0;
        int attempts = 40;

        for (int i = 0; i < attempts; i++) {
            // 2) 경합 실행: 매 시도마다 새로 로그인하고 refresh와 logout을 래치로 동시에 출발시킨다.
            //    logout 지연을 100µs씩 늘려 두 요청의 선후 관계를 0~3.9ms 범위에서 고르게 훑는다
            String cookie = api.login(email, AuthApi.PASSWORD).refreshCookie();
            int delayMicros = i * 100;
            startTogether(List.<Callable<AuthApi.Response>>of(
                    () -> api.refresh(cookie),
                    () -> {
                        TimeUnit.MICROSECONDS.sleep(delayMicros);
                        return api.logout(cookie);
                    }));

            // 3) 확인·정리: logout이 끝난 뒤 살아 있는 토큰이 있으면 결함으로 센다.
            //    다음 시도가 이전 잔여 토큰에 오염되지 않도록 남은 토큰은 폐기한다
            survived += liveTokens(email) > 0 ? 1 : 0;
            jdbc.update("update refresh_tokens set revoked_at = current_timestamp where revoked_at is null "
                    + "and user_id = (select id from users where email = ?)", email);
        }

        // 4) 판정: 한 번이라도 남았다면 실패. 결함이 있을 때는 10회 넘게 남는다(관측 13~22)
        assertThat(survived).as("%d번 중 로그아웃 뒤에도 살아 있는 토큰이 남은 횟수", attempts).isZero();
    }

    /**
     * 같은 사용자의 서로 다른 기기 5대가 각자의 쿠키로 동시에 refresh해도 교착·실패 없이 전부 200인지 확인한다.
     * 사용자 행 잠금이 같은 사용자의 요청을 한 줄로 세우므로, 잠금 순서가 꼬이거나 잠금 대기가 시간 초과로 끝나는 결함을 막는다.
     * 5회 반복.
     */
    @RepeatedTest(5)
    void concurrentRefreshOfDifferentDevicesOfSameUserAllSucceed() throws Exception {
        // 1) 준비: 같은 사용자가 기기 5대로 각각 로그인해 서로 다른 family의 쿠키를 얻는다
        AuthApi api = new AuthApi(port);
        String email = AuthApi.newEmail();
        api.signup(email, AuthApi.PASSWORD, "n");
        List<String> cookies = IntStream.range(0, 5).mapToObj(i -> {
            try {
                return api.login(email, AuthApi.PASSWORD).refreshCookie();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).toList();

        // 2) 동시 실행: 기기마다 자기 쿠키로 동시에 refresh한다(서로 다른 토큰이라 재사용 감지가 일어나면 안 된다)
        List<AuthApi.Response> responses = startTogether(cookies.stream()
                .<Callable<AuthApi.Response>>map(cookie -> () -> api.refresh(cookie))
                .toList());

        // 3) 판정: 전부 200이고, 받은 새 쿠키로 다시 refresh해도 200이다(다른 기기의 토큰이 잘못 폐기되지 않음)
        assertThat(responses).extracting(AuthApi.Response::status).containsOnly(200);
        for (AuthApi.Response response : responses) {
            assertThat(api.refresh(response.refreshCookie()).status()).isEqualTo(200);
        }
    }

    /**
     * 사용자 행 잠금을 다른 트랜잭션이 쥐고 있어 잠금 대기가 시간 초과될 때 refresh가 503 TEMPORARILY_UNAVAILABLE과
     * Retry-After: 1로 응답하고, 쿠키를 지우지 않으며 토큰을 소모하지 않아 잠금이 풀린 뒤 같은 쿠키로 성공하는지 확인한다.
     * 시간 초과를 500으로 응답하거나, 폐기 UPDATE만 커밋돼 사용자가 조용히 로그아웃되거나, 쿠키가 지워져 재로그인을 강요하는 결함을 막는다.
     */
    @Test
    void lockWaitTimeoutOnRefreshReturns503WithoutConsumingToken() throws Exception {
        // 1) 준비: 로그인해 사용자 id와 refresh 쿠키를 얻는다
        AuthApi api = new AuthApi(port);
        AuthApi.Response login = api.signupAndLogin(AuthApi.newEmail());
        long userId = login.body().get("user").get("id").asLong();
        String cookie = login.refreshCookie();

        // 2) 시간 초과 유도: 다른 트랜잭션이 사용자 행을 쥔 채 refresh하면 서버의 잠금 대기 상한(3초)을 넘긴다
        AuthApi.Response timedOut;
        try (UserRowLock ignored = lockUserRow(userId)) {
            timedOut = api.refresh(cookie);
        }

        // 3) 시간 초과 응답 판정: 503 + 코드 + Retry-After, 쿠키는 건드리지 않는다
        assertThat(timedOut.status()).isEqualTo(503);
        assertThat(timedOut.code()).isEqualTo("TEMPORARILY_UNAVAILABLE");
        assertThat(timedOut.retryAfter()).isEqualTo("1");
        assertThat(timedOut.setCookie()).as("시간 초과가 쿠키를 지우면 안 된다").isNull();

        // 4) 토큰 미소모 판정: 롤백됐으므로 잠금이 풀린 뒤 같은 쿠키로 refresh가 성공한다
        assertThat(api.refresh(cookie).status()).isEqualTo(200);
    }

    /**
     * 로그아웃이 잠금 대기 시간 초과에 걸리면 204가 아니라 503이고 쿠키를 지우지 않으며, 잠금이 풀린 뒤 다시 logout하면 204로 폐기가 완료되는지 확인한다.
     * 서버에서 폐기가 안 됐는데 성공(204)이나 쿠키 삭제로 응답해 화면과 서버 상태가 어긋나는 결함을 막는다.
     */
    @Test
    void lockWaitTimeoutOnLogoutReturns503AndRetryRevokesToken() throws Exception {
        // 1) 준비: 로그인해 사용자 id와 refresh 쿠키를 얻는다
        AuthApi api = new AuthApi(port);
        String email = AuthApi.newEmail();
        AuthApi.Response login = api.signupAndLogin(email);
        long userId = login.body().get("user").get("id").asLong();
        String cookie = login.refreshCookie();

        // 2) 시간 초과 유도: 사용자 행을 다른 트랜잭션이 쥔 채 logout한다
        AuthApi.Response timedOut;
        try (UserRowLock ignored = lockUserRow(userId)) {
            timedOut = api.logout(cookie);
        }

        // 3) 시간 초과 응답 판정: 503 + 코드 + Retry-After, 쿠키는 지우지 않고 토큰은 아직 살아 있다
        assertThat(timedOut.status()).isEqualTo(503);
        assertThat(timedOut.code()).isEqualTo("TEMPORARILY_UNAVAILABLE");
        assertThat(timedOut.retryAfter()).isEqualTo("1");
        assertThat(timedOut.setCookie()).as("폐기가 안 됐는데 쿠키를 지우면 안 된다").isNull();
        assertThat(liveTokens(email)).isEqualTo(1);

        // 4) 재시도 판정: 잠금이 풀린 뒤 다시 logout하면 204이고 토큰이 폐기돼 refresh도 401이다
        assertThat(api.logout(cookie).status()).isEqualTo(204);
        assertThat(liveTokens(email)).isZero();
        assertThat(api.refresh(cookie).status()).isEqualTo(401);
    }

    /** 다른 트랜잭션이 잡고 있는 사용자 행 잠금. close()로 풀린다. */
    private final class UserRowLock implements AutoCloseable {
        private final CountDownLatch release = new CountDownLatch(1);
        private final ExecutorService holder = Executors.newSingleThreadExecutor();

        /** 별도 스레드의 트랜잭션에서 사용자 행을 FOR UPDATE로 잡고, 잡힐 때까지 기다린다. */
        UserRowLock(long userId) throws Exception {
            // 1) 잠금 점유: 트랜잭션을 열어 행을 잠그고 close()가 불릴 때까지 커밋하지 않는다
            CountDownLatch locked = new CountDownLatch(1);
            AtomicReference<Throwable> holderError = new AtomicReference<>();
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            holder.submit(() -> {
                try {
                    tx.executeWithoutResult(status -> {
                        jdbc.queryForObject("select id from users where id = ? for update", Long.class, userId);
                        locked.countDown();
                        try {
                            release.await(30, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    });
                } catch (Throwable t) {
                    holderError.set(t);
                    locked.countDown();
                }
            });

            // 2) 점유 확인: 잠금이 실제로 잡힌 뒤에만 돌아와 테스트가 잠금 없이 진행되는 것을 막는다
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(holderError.get()).isNull();
        }

        /** 트랜잭션을 끝내 잠금을 푼다. */
        @Override
        public void close() {
            // 1) 잠금 해제: 대기 중인 점유 스레드를 풀어 트랜잭션을 마친다
            release.countDown();
            holder.shutdown();
        }
    }

    /** 사용자 행 잠금을 잡고 돌려준다. try-with-resources로 해제한다. */
    private UserRowLock lockUserRow(long userId) throws Exception {
        // 1) 위임: 점유 객체를 만든다
        return new UserRowLock(userId);
    }

    /** 해당 이메일 사용자의 폐기되지 않은 refresh 토큰 수. */
    private int liveTokens(String email) {
        // 1) 조회: refresh_tokens와 users를 조인해, 폐기 시각이 비어 있는(살아 있는) 토큰만 센다
        return jdbc.queryForObject("select count(*) from refresh_tokens t join users u on u.id = t.user_id "
                + "where u.email = ? and t.revoked_at is null", Integer.class, email);
    }

    /**
     * 모든 작업을 별도 스레드에 올려 두고 래치로 동시에 출발시킨 뒤 결과를 모은다.
     * ready 래치로 모든 스레드가 준비된 것을 확인하고 start 래치 하나로 한꺼번에 풀어, 스레드 기동 시간 차이로 경합이 사라지는 것을 막는다.
     */
    private static <T> List<T> startTogether(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        // 1) 스레드 준비: 작업 수만큼 스레드를 만들고, 각 작업이 준비 완료를 알린 뒤 출발 신호(start)를 기다리게 한다.
        //    스레드 기동 시간 차이로 경합이 사라지는 것을 막으려는 것이다
        try {
            CountDownLatch ready = new CountDownLatch(tasks.size());
            CountDownLatch start = new CountDownLatch(1);
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.call();
                }));
            }

            // 2) 동시 출발: 모든 스레드가 준비된 것을 확인한 뒤 래치 하나로 한꺼번에 출발시킨다
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            // 3) 결과 수집: 제출 순서대로 결과를 모은다. 60초 안에 안 끝나면(교착 의심) 실패시켜 테스트가 멈추지 않게 한다
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
