package com.sist.backend;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
@Disabled("MySQL/Redis 외부 인프라가 필요한 전체 컨텍스트 통합 테스트")
class BackendApplicationTests {

	@Test
	void contextLoads() {
	}

}
