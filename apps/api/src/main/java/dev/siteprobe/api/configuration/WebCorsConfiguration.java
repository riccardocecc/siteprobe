package dev.siteprobe.api.configuration;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
public class WebCorsConfiguration implements WebMvcConfigurer {

	private final CorsProperties properties;

	public WebCorsConfiguration(CorsProperties properties) {
		this.properties = properties;
	}

	@Override
	public void addCorsMappings(CorsRegistry registry) {
		registry.addMapping("/api/**")
			.allowedOrigins(properties.allowedOrigins().toArray(String[]::new))
			.allowedMethods("GET", "POST", "DELETE", "OPTIONS")
			.allowedHeaders("Content-Type", "X-Cancel-Token", "X-Correlation-Id")
			.exposedHeaders("Location", "X-Correlation-Id")
			.allowCredentials(false)
			.maxAge(properties.maxAgeSeconds());
	}
}
