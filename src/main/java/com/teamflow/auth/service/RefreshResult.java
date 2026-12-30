package com.teamflow.auth.service;

/**
 * refresh 결과. 실패도 예외 대신 값으로 돌려준다.
 * 재사용 감지 시 "전부 폐기"가 커밋돼야 하는데, 트랜잭션 안에서 예외를 던지면 롤백되기 때문이다.
 */
public sealed interface RefreshResult {

    /** rotation 성공. 새로 발급한 토큰을 담는다. */
    record Success(IssuedTokens tokens) implements RefreshResult {
    }

    /** reuseDetected=true면 폐기된 토큰이 다시 들어와 그 사용자의 토큰을 전부 폐기했다는 뜻이다. */
    record Failure(boolean reuseDetected) implements RefreshResult {
    }
}
