package com.teamflow.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import com.teamflow.realtime.dto.PingRequest;
import com.teamflow.realtime.dto.PongResponse;
import org.junit.jupiter.api.Test;

class PingControllerTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final PingController controller =
            new PingController(Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void echoesNonceAndClientTimeAndStampsServerTime() {
        PongResponse pong = controller.ping(new PingRequest("abc-123", 1_700_000_000_000L));

        assertThat(pong.nonce()).isEqualTo("abc-123");
        assertThat(pong.clientTime()).isEqualTo(1_700_000_000_000L);
        assertThat(pong.serverTime()).isEqualTo(NOW.toEpochMilli());
    }
}
