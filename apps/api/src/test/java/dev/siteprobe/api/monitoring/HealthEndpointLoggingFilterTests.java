package dev.siteprobe.api.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@ExtendWith(OutputCaptureExtension.class)
class HealthEndpointLoggingFilterTests {

	private final HealthEndpointLoggingFilter filter = new HealthEndpointLoggingFilter();

	@Test
	void logsHealthEndpointCalls(CapturedOutput output) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter.doFilter(request, response, new MockFilterChain());

		assertThat(output).contains("health_endpoint_called method=GET path=/actuator/health status=200 duration_ms=");
	}

	@Test
	void doesNotLogOtherEndpointCalls(CapturedOutput output) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/info");

		filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

		assertThat(output).doesNotContain("health_endpoint_called");
	}
}
