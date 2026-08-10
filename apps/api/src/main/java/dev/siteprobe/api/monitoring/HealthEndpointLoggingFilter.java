package dev.siteprobe.api.monitoring;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class HealthEndpointLoggingFilter extends OncePerRequestFilter {

	private static final Logger LOGGER = LoggerFactory.getLogger(HealthEndpointLoggingFilter.class);
	private static final String HEALTH_ENDPOINT = "/actuator/health";

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !HEALTH_ENDPOINT.equals(request.getRequestURI());
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
			throws ServletException, IOException {
		long startedAt = System.nanoTime();

		try {
			filterChain.doFilter(request, response);
		}
		finally {
			long durationMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
			LOGGER.info("health_endpoint_called method={} path={} status={} duration_ms={}", request.getMethod(),
					request.getRequestURI(), response.getStatus(), durationMillis);
		}
	}
}
