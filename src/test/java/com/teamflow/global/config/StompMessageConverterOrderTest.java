package com.teamflow.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import com.teamflow.realtime.dto.PingRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.messaging.Message;
import org.springframework.messaging.converter.CompositeMessageConverter;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.MimeTypeUtils;

/**
 * Spring Boot도 STOMP용 JSON 변환기를 등록하므로, 실제 컨텍스트에서 엄격한 변환기가 먼저 선택되는지 확인한다.
 * (이 확인이 없을 때 실서버에서 "5"가 long으로 변환되는 것을 발견했다.)
 */
@SpringBootTest
@ActiveProfiles("test")
class StompMessageConverterOrderTest {

    @Autowired
    @Qualifier("brokerMessageConverter")
    CompositeMessageConverter converter;

    /** content-type이 JSON인 STOMP 메시지를 만든다. */
    private Message<byte[]> json(String body) {
        // 1) JSON 메시지 만들기: 실제 STOMP SEND처럼 content-type을 JSON으로 붙인 바이트 메시지를 만든다
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create();
        accessor.setContentType(MimeTypeUtils.APPLICATION_JSON);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(body.getBytes(StandardCharsets.UTF_8), accessor.getMessageHeaders());
    }

    /** 타입이 맞으면 정상 변환된다. */
    @Test
    void wellTypedPayloadConverts() {
        // 1) 실행·판정: 타입이 맞는 페이로드는 실제 브로커 변환기로 PingRequest가 된다
        PingRequest req = (PingRequest) converter.fromMessage(json("{\"nonce\":\"a\",\"clientTime\":5}"), PingRequest.class);
        assertThat(req.clientTime()).isEqualTo(5L);
    }

    /** 숫자 자리의 문자열 "5"는 변환 오류다. */
    @Test
    void stringNumberIsRejected() {
        // 1) 실행·판정: 문자열 "5"를 숫자로 바꿔 주지 않고 변환 예외가 난다(Boot 변환기가 먼저 잡히면 통과해 버린다)
        assertThatThrownBy(() -> converter.fromMessage(json("{\"nonce\":\"a\",\"clientTime\":\"5\"}"), PingRequest.class))
                .isInstanceOf(MessageConversionException.class);
    }

    /** 문자열 자리의 숫자 nonce는 변환 오류다. */
    @Test
    void numericNonceIsRejected() {
        // 1) 실행·판정: 숫자 nonce를 문자열로 바꿔 주지 않고 변환 예외가 난다
        assertThatThrownBy(() -> converter.fromMessage(json("{\"nonce\":5,\"clientTime\":1}"), PingRequest.class))
                .isInstanceOf(MessageConversionException.class);
    }
}
