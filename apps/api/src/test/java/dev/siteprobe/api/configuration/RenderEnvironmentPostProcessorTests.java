package dev.siteprobe.api.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

class RenderEnvironmentPostProcessorTests {

	private final RenderEnvironmentPostProcessor processor = new RenderEnvironmentPostProcessor();

	@Test
	void convertsTheRenderPostgresConnectionStringToJdbcProperties() {
		MockEnvironment environment = environment(Map.of(
				"DATABASE_URL", "postgresql://siteprobe:p%40ss@db.internal:5432/siteprobe?sslmode=require"));

		processor.postProcessEnvironment(environment, null);

		assertThat(environment.getProperty("spring.datasource.url"))
			.isEqualTo("jdbc:postgresql://db.internal:5432/siteprobe?sslmode=require");
		assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("siteprobe");
		assertThat(environment.getProperty("spring.datasource.password")).isEqualTo("p@ss");
	}

	@Test
	void keepsExplicitSpringDatasourceConfiguration() {
		MockEnvironment environment = environment(Map.of(
				"DATABASE_URL", "postgresql://render:secret@db.internal/render",
				"spring.datasource.url", "jdbc:postgresql://explicit:5432/siteprobe"));

		processor.postProcessEnvironment(environment, null);

		assertThat(environment.getProperty("spring.datasource.url"))
			.isEqualTo("jdbc:postgresql://explicit:5432/siteprobe");
		assertThat(environment.getProperty("spring.datasource.username")).isNull();
	}

	@Test
	void derivesThePublicApiUrlFromTheRenderHostname() {
		MockEnvironment environment = environment(Map.of(
				"RENDER_EXTERNAL_HOSTNAME", "siteprobe-api.onrender.com",
				"siteprobe.public-base-url", "http://localhost:3000"));

		processor.postProcessEnvironment(environment, null);

		assertThat(environment.getProperty("siteprobe.public-base-url"))
			.isEqualTo("https://siteprobe-api.onrender.com");
	}

	private static MockEnvironment environment(Map<String, Object> values) {
		MockEnvironment environment = new MockEnvironment();
		environment.getPropertySources().addFirst(new MapPropertySource("render", values));
		return environment;
	}
}
