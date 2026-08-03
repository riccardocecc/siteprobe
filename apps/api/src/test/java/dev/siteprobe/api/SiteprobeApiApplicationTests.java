package dev.siteprobe.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DisplayName("SiteProbe application context")
class SiteprobeApiApplicationTests {

	@Test
	void contextLoads() {
	}

}
