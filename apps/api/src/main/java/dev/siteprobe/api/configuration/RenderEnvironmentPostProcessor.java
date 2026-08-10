package dev.siteprobe.api.configuration;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.util.StringUtils;

/**
 * Adapts Render's standard environment variables to Spring Boot properties.
 */
public final class RenderEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

	private static final String PROPERTY_SOURCE_NAME = "siteprobeRenderEnvironment";

	@Override
	public void postProcessEnvironment(
			ConfigurableEnvironment environment, SpringApplication application) {
		Map<String, Object> properties = new LinkedHashMap<>();
		addDatabaseProperties(environment, properties);
		addPublicBaseUrl(environment, properties);
		if (!properties.isEmpty()) {
			MapPropertySource propertySource = new MapPropertySource(PROPERTY_SOURCE_NAME, properties);
			if (environment.getPropertySources().contains(
					StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
				environment.getPropertySources().addAfter(
						StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, propertySource);
			}
			else {
				environment.getPropertySources().addFirst(propertySource);
			}
		}
	}

	private static void addDatabaseProperties(
			ConfigurableEnvironment environment, Map<String, Object> properties) {
		String databaseUrl = environment.getProperty("DATABASE_URL");
		if (!StringUtils.hasText(databaseUrl)
				|| StringUtils.hasText(environment.getProperty("spring.datasource.url"))) {
			return;
		}
		DatabaseConnection connection = parseDatabaseUrl(databaseUrl);
		properties.put("spring.datasource.url", connection.jdbcUrl());
		properties.put("spring.datasource.username", connection.username());
		properties.put("spring.datasource.password", connection.password());
	}

	private static void addPublicBaseUrl(
			ConfigurableEnvironment environment, Map<String, Object> properties) {
		String hostname = environment.getProperty("RENDER_EXTERNAL_HOSTNAME");
		String configured = environment.getProperty("siteprobe.public-base-url");
		if (StringUtils.hasText(hostname)
				&& (!StringUtils.hasText(configured) || configured.equals("http://localhost:3000"))) {
			properties.put("siteprobe.public-base-url", "https://" + hostname);
		}
	}

	static DatabaseConnection parseDatabaseUrl(String value) {
		try {
			URI source = new URI(value);
			if (!(source.getScheme().equals("postgres") || source.getScheme().equals("postgresql"))
					|| !StringUtils.hasText(source.getHost()) || !StringUtils.hasText(source.getPath())) {
				throw invalidDatabaseUrl();
			}
			String userInfo = source.getUserInfo();
			int separator = userInfo == null ? -1 : userInfo.indexOf(':');
			if (separator <= 0) {
				throw invalidDatabaseUrl();
			}
			URI jdbcTarget = new URI(
					"postgresql", null, source.getHost(), source.getPort(),
					source.getPath(), source.getQuery(), null);
			return new DatabaseConnection(
					"jdbc:" + jdbcTarget,
					userInfo.substring(0, separator),
					userInfo.substring(separator + 1));
		}
		catch (URISyntaxException | NullPointerException exception) {
			throw invalidDatabaseUrl(exception);
		}
	}

	private static IllegalStateException invalidDatabaseUrl() {
		return new IllegalStateException(
				"DATABASE_URL must be a PostgreSQL URL containing credentials, host and database name.");
	}

	private static IllegalStateException invalidDatabaseUrl(Exception cause) {
		return new IllegalStateException(
				"DATABASE_URL must be a PostgreSQL URL containing credentials, host and database name.",
				cause);
	}

	@Override
	public int getOrder() {
		return Ordered.LOWEST_PRECEDENCE;
	}

	record DatabaseConnection(String jdbcUrl, String username, String password) {
	}
}
