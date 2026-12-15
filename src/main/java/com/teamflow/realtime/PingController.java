package com.teamflow.realtime;

import java.time.Clock;

import com.teamflow.realtime.dto.PingRequest;
import com.teamflow.realtime.dto.PongResponse;
import jakarta.validation.Valid;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.stereotype.Controller;

/**
 * 연결 확인용 ping/pong. 보낸 세션에만 응답한다(broadcast=false).
 * 0단계에는 Principal이 없으므로 Spring이 세션 ID를 user로 사용해 전달한다.
 */
@Controller
public class PingController {

    private final Clock clock;

    public PingController(Clock clock) {
        this.clock = clock;
    }

    @MessageMapping("/ping")
    @SendToUser(destinations = "/queue/pong", broadcast = false)
    public PongResponse ping(@Valid @Payload PingRequest request) {
        return new PongResponse(request.nonce(), request.clientTime(), clock.millis());
    }
}
