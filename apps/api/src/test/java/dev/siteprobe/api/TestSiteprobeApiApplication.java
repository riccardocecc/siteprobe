package dev.siteprobe.api;

import org.springframework.boot.SpringApplication;

public final class TestSiteprobeApiApplication {

	public static void main(String[] args) {
		SpringApplication.from(SiteprobeApiApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
