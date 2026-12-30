package com.teamflow;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** test 프로필로 전체 스프링 컨텍스트가 뜨는지 확인한다(설정·빈 연결 오류 조기 발견). */
@SpringBootTest
@ActiveProfiles("test")
class TeamflowApplicationTests {

    /** 컨텍스트 기동만 확인한다. */
    @Test
    void contextLoads() {
    }
}
