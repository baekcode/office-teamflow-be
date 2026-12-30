package com.teamflow.realtime;

import java.time.Clock;

import com.teamflow.global.security.StompDestinationPolicy;
import com.teamflow.realtime.dto.PingRequest;
import com.teamflow.realtime.dto.PongResponse;
import jakarta.validation.Valid;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.stereotype.Controller;

/**
 * 연결 확인용 ping/pong. 보낸 세션에만 응답한다(broadcast=false).
 * Principal(name=userId)은 STOMP CONNECT 인증에서 붙는다. broadcast=false라 같은 사용자의 다른 세션에는 가지 않는다.
 */
@Controller
public class PingController {

    private final Clock clock;

    /** 테스트에서 serverTime을 고정할 수 있도록 Clock을 주입받는다. */
    public PingController(Clock clock) {
        this.clock = clock;
    }

    /** /app/ping 요청을 받아 nonce·clientTime을 그대로 돌려주고 서버 처리 시각을 붙인다. */
    @MessageMapping("/ping")
    @SendToUser(destinations = StompDestinationPolicy.PONG_QUEUE, broadcast = false)
    public PongResponse ping(@Valid @Payload PingRequest request) {
        // 1) pong 응답: nonce와 clientTime을 그대로 돌려줘 클라이언트가 왕복 시간을 재게 하고, 서버 시각을 찍는다.
        //    @SendToUser(broadcast=false)라 보낸 세션에만 간다
        return new PongResponse(request.nonce(), request.clientTime(), clock.millis());
    }
}
