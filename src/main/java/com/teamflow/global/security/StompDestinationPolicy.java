package com.teamflow.global.security;

import java.security.Principal;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * 클라이언트가 SUBSCRIBE·SEND할 수 있는 destination의 허용 목록. STOMP destination 규칙은 이 클래스 한곳에만 둔다.
 * <ul>
 *   <li>모든 destination: 패턴 문자({@code * ? { }})가 있으면 거부한다. simple broker는 구독 destination을
 *       Ant 패턴·정규식으로 해석하므로, 패턴이 섞이면 다른 사용자의 큐와 매칭될 수 있다.</li>
 *   <li>SUBSCRIBE: {@link #subscriptionRules}에 있는 규칙 중 하나와 맞아야 한다. 지금은 정확히 일치하는 개인 큐 두 개뿐이다.</li>
 *   <li>SEND: {@code /app/} 아래만 허용한다(브로커 destination 직접 발행 금지).</li>
 * </ul>
 * 3단계에서 {@code /topic/boards/{id}}를 열 때는 숫자 id를 파싱하고 보드 권한을 검사하는 규칙을
 * {@link #subscriptionRules}에 추가한다.
 */
@Component
public class StompDestinationPolicy {

    /** @SendToUser용 destination(사용자 prefix 제외). */
    public static final String PONG_QUEUE = "/queue/pong";
    public static final String ERRORS_QUEUE = "/queue/errors";

    static final String USER_PREFIX = "/user";
    static final String APP_PREFIX = "/app/";

    /** 클라이언트가 구독할 수 있는 개인 큐. 정확히 일치해야 한다. */
    static final Set<String> USER_QUEUE_SUBSCRIPTIONS = Set.of(USER_PREFIX + PONG_QUEUE, USER_PREFIX + ERRORS_QUEUE);

    /** 구독 규칙 하나. 인증된 사용자와 (패턴 문자가 없는) destination을 받아 허용 여부를 돌려준다. */
    @FunctionalInterface
    interface SubscriptionRule {
        /** 이 규칙이 destination 구독을 허용하면 true. */
        boolean allows(Principal user, String destination);
    }

    private final List<SubscriptionRule> subscriptionRules = List.of(
            (user, destination) -> USER_QUEUE_SUBSCRIPTIONS.contains(destination)
    );

    /** 패턴 문자가 없고, 구독 규칙 중 하나라도 허용하면 구독할 수 있다. */
    public boolean canSubscribe(Principal user, String destination) {
        // 1) 구독 판정: 보안상 패턴 문자가 있으면 바로 거부하고(simple broker가 패턴으로 해석해 남의 큐를 볼 수 있다),
        //    규칙 중 하나라도 허용해야 통과한다. 2단계부터 보드·워크스페이스 규칙을 이 목록에 더한다
        if (!isLiteral(destination)) {
            return false;
        }
        return subscriptionRules.stream().anyMatch(rule -> rule.allows(user, destination));
    }

    /** 패턴 문자가 없는 /app/... 경로로만 보낼 수 있다(컨트롤러 @MessageMapping으로만 간다). */
    public boolean canSend(Principal user, String destination) {
        // 1) 발행 판정: 클라이언트는 /app 아래 컨트롤러로만 보낼 수 있다. 브로커 목적지(/topic, /queue)에 직접 발행하면
        //    서버 검증 없이 다른 구독자에게 전달되므로 막는다. 패턴 문자도 거부한다
        return isLiteral(destination)
                && destination.startsWith(APP_PREFIX)
                && destination.length() > APP_PREFIX.length();
    }

    /** null·빈 값·패턴 문자(* ? { })가 있으면 false. */
    static boolean isLiteral(String destination) {
        // 1) 리터럴 확인: 비어 있거나 * ? { } 가 하나라도 있으면 패턴으로 해석될 수 있어 거부한다
        if (destination == null || destination.isEmpty()) {
            return false;
        }
        for (int i = 0; i < destination.length(); i++) {
            switch (destination.charAt(i)) {
                case '*', '?', '{', '}' -> {
                    return false;
                }
                default -> {
                }
            }
        }
        return true;
    }
}
