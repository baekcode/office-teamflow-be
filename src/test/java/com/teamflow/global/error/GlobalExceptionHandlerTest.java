package com.teamflow.global.error;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** GlobalExceptionHandler의 잠금 대기 초과 처리(503 + Retry-After)를 직접 호출해 검증한다. */
class GlobalExceptionHandlerTest {

    GlobalExceptionHandler handler = new GlobalExceptionHandler();

    /** 잠금 초과와 그 하위 예외는 503 TEMPORARILY_UNAVAILABLE + Retry-After: 1이고, 본문에 예외 메시지(SQL)가 없다. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lockTimeoutIs503WithRetryAfter(boolean subclass) {
        // 1) 준비: H2가 실제로 던지는 기본 타입과 하위 타입(CannotAcquireLockException) 둘 다 본다
        String internal = "select u1_0.id from users u1_0 where u1_0.id=? for update";
        PessimisticLockingFailureException ex = subclass
                ? new CannotAcquireLockException(internal)
                : new PessimisticLockingFailureException(internal);

        // 2) 실행
        ResponseEntity<ErrorResponse> response = handler.handleLockTimeout(ex);

        // 3) 판정: 상태·헤더·코드가 계약대로이고 내부 메시지는 응답에 없다
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
        assertThat(response.getBody().code()).isEqualTo("TEMPORARILY_UNAVAILABLE");
        assertThat(response.getBody().message()).isEqualTo(ErrorCode.TEMPORARILY_UNAVAILABLE.defaultMessage())
                .doesNotContain("select");
    }

    /** 오류 코드 표: TEMPORARILY_UNAVAILABLE은 503이다. */
    @Test
    void temporarilyUnavailableIs503() {
        // 1) 판정: 클라이언트가 상태로도 재시도 여부를 판단할 수 있게 503으로 고정한다
        assertThat(ErrorCode.TEMPORARILY_UNAVAILABLE.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }
}
