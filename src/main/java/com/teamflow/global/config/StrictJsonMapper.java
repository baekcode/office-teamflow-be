package com.teamflow.global.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;

/**
 * 스칼라 타입 강제 변환을 끈 ObjectMapper 복사본. STOMP 페이로드 전용이다.
 * 예: 문자열 "5" → long, 숫자 5 → String, 5.5 → long, true → String 을 모두 변환 오류(INVALID_PAYLOAD)로 만든다.
 * Spring의 전역 ObjectMapper(REST)는 바꾸지 않는다.
 */
public final class StrictJsonMapper {

    /** 정적 메서드만 쓰는 유틸리티 클래스다. */
    private StrictJsonMapper() {
    }

    /** 전달받은 ObjectMapper를 복사한 뒤 스칼라 강제 변환을 끈다. 원본(REST용 전역 매퍼)은 바뀌지 않는다. */
    public static ObjectMapper from(ObjectMapper base) {
        // 1) 복사: Boot 기본 ObjectMapper 설정(모듈 등)은 유지하되 원본은 건드리지 않게 복사본을 고친다
        ObjectMapper mapper = base.copy();

        // 2) 강제 변환 금지: 문자열·불리언→숫자, 실수→정수, 숫자·불리언→문자열, 문자열·숫자→불리언을 모두 실패로 만든다.
        //    "5"가 숫자로 통과하는 등 타입이 틀린 페이로드를 검증 전에 막기 위해서다
        for (LogicalType numeric : new LogicalType[]{LogicalType.Integer, LogicalType.Float}) {
            mapper.coercionConfigFor(numeric)
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        }
        mapper.coercionConfigFor(LogicalType.Integer)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
        mapper.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        mapper.coercionConfigFor(LogicalType.Boolean)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
        return mapper;
    }
}
