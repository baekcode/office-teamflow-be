package com.teamflow.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** 테스트에서 시간을 앞으로 돌리기 위한 Clock. */
public class MutableClock extends Clock {

    private volatile Instant now;

    /** 시작 시각을 받는다. */
    public MutableClock(Instant start) {
        this.now = start;
    }

    /** 시각을 지정한 값으로 되돌린다(테스트 간 독립을 위해). */
    public void set(Instant instant) {
        now = instant;
    }

    /** 시각을 앞으로 돌린다(만료 재현용). */
    public void advance(Duration duration) {
        // 1) 시간 이동: 만료 같은 시간 의존 동작을 기다리지 않고 확인하려고 현재 시각을 앞으로 옮긴다
        now = now.plus(duration);
    }

    /** 항상 UTC. */
    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    /** 시간대는 바꾸지 않고 자기 자신을 돌려준다. */
    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    /** 현재 설정된 시각. */
    @Override
    public Instant instant() {
        return now;
    }
}
