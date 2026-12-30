package com.teamflow.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import com.teamflow.realtime.dto.PingRequest;
import com.teamflow.realtime.dto.PongResponse;
import org.junit.jupiter.api.Test;

/** ping 컨트롤러 단위 테스트(고정 Clock). */
class PingControllerTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final PingController controller =
            new PingController(Clock.fixed(NOW, ZoneOffset.UTC));

    /** nonce·clientTime은 그대로 돌려주고 serverTime은 고정 시계 값이다. */
    @Test
    void echoesNonceAndClientTimeAndStampsServerTime() {
        // 1) 실행: 고정 시계를 쓰는 컨트롤러로 ping을 처리한다
        PongResponse pong = controller.ping(new PingRequest("abc-123", 1_700_000_000_000L));

        // 2) 판정: nonce·clientTime은 그대로 돌아오고 serverTime은 서버 시계 값이다
        assertThat(pong.nonce()).isEqualTo("abc-123");
        assertThat(pong.clientTime()).isEqualTo(1_700_000_000_000L);
        assertThat(pong.serverTime()).isEqualTo(NOW.toEpochMilli());
    }
}
