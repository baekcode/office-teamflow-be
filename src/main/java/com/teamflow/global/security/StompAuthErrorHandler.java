package com.teamflow.global.security;

import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

/**
 * 인터셉터에서 던진 {@link StompAuthException}을 ERROR 프레임(message 헤더 = UNAUTHORIZED/FORBIDDEN)으로 바꾼다.
 * 그 밖의 오류는 내부 메시지가 새지 않게 일반 코드로 보낸다. Spring은 ERROR 프레임을 보낸 뒤 연결을 닫는다.
 */
public class StompAuthErrorHandler extends StompSubProtocolErrorHandler {

    private static final byte[] EMPTY = new byte[0];

    /** 클라이언트 프레임 처리 중 난 예외를 ERROR 프레임으로 만든다. 클라이언트가 receipt를 요청했으면 receipt-id도 붙인다. */
    @Override
    public Message<byte[]> handleClientMessageProcessingError(Message<byte[]> clientMessage, Throwable ex) {
        // 1) 코드 결정: 인증·권한 예외면 그 코드(UNAUTHORIZED/FORBIDDEN)를, 그 밖은 보안상 내부 정보 없이 INTERNAL_ERROR만 쓴다
        StompAuthException auth = findAuthException(ex);
        String code = auth != null ? auth.code() : "INTERNAL_ERROR";

        // 2) ERROR 프레임: 클라이언트가 분기할 수 있게 코드를 message 헤더에 넣고 본문은 비운다.
        //    receipt를 요청했으면 receipt-id로 되돌려 어떤 프레임이 거부됐는지 알 수 있게 한다
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
        accessor.setMessage(code);
        accessor.setLeaveMutable(true);
        if (clientMessage != null) {
            StompHeaderAccessor clientAccessor = StompHeaderAccessor.wrap(clientMessage);
            String receipt = clientAccessor.getReceipt();
            if (receipt != null) {
                accessor.setReceiptId(receipt);
            }
        }
        return MessageBuilder.createMessage(EMPTY, accessor.getMessageHeaders());
    }

    /** 채널이 예외를 감싸서 던지므로 원인 체인을 따라가 StompAuthException을 찾는다. */
    private static StompAuthException findAuthException(Throwable ex) {
        // 1) 원인 추적: Spring이 예외를 감싸서 넘기므로 cause 사슬을 따라가며 StompAuthException을 찾는다. 자기 자신을 가리키는 cause에서는 멈춘다
        Throwable current = ex;
        while (current != null) {
            if (current instanceof StompAuthException auth) {
                return auth;
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return null;
    }
}
