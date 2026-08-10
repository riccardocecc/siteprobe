package dev.siteprobe.api.rules;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

@Component
public class RuleCatalog {

	private final Map<String, RuleDescriptor> descriptors;

	public RuleCatalog(ResourcePatternResolver resources, ObjectMapper objectMapper) {
		this.descriptors = load(resources, objectMapper);
	}

	public List<RuleDescriptor> descriptors() {
		return List.copyOf(descriptors.values());
	}

	private static Map<String, RuleDescriptor> load(
			ResourcePatternResolver resources, ObjectMapper objectMapper) {
		try {
			Resource[] files = resources.getResources("classpath*:rules/*.json");
			if (files.length == 0) {
				throw new IllegalStateException("No rule descriptors were packaged with the application.");
			}
			Arrays.sort(files, java.util.Comparator.comparing(Resource::getFilename));
			Map<String, RuleDescriptor> loaded = new LinkedHashMap<>();
			for (Resource file : files) {
				byte[] bytes = file.getInputStream().readAllBytes();
				String document = new String(bytes, StandardCharsets.UTF_8).stripLeading();
				List<RuleDescriptor> descriptors = document.startsWith("[")
						? List.of(objectMapper.readValue(bytes, RuleDescriptor[].class))
						: List.of(objectMapper.readValue(bytes, RuleDescriptor.class));
				for (RuleDescriptor descriptor : descriptors) {
					if (loaded.putIfAbsent(descriptor.ruleId(), descriptor) != null) {
						throw new IllegalStateException("Duplicate rule descriptor " + descriptor.ruleId() + ".");
					}
				}
			}
			for (RuleDescriptor descriptor : loaded.values()) {
				for (String dependency : descriptor.dependencies()) {
					if (!loaded.containsKey(dependency)) {
						throw new IllegalStateException(descriptor.ruleId()
								+ " depends on unknown rule " + dependency + ".");
					}
				}
			}
			validateAcyclic(loaded);
			return Map.copyOf(loaded);
		}
		catch (IOException exception) {
			throw new IllegalStateException("The rule catalog could not be loaded.", exception);
		}
	}

	private static void validateAcyclic(Map<String, RuleDescriptor> descriptors) {
		java.util.Set<String> resolved = new java.util.HashSet<>();
		java.util.Set<String> remaining = new java.util.HashSet<>(descriptors.keySet());
		while (!remaining.isEmpty()) {
			List<String> ready = remaining.stream()
				.filter(ruleId -> resolved.containsAll(descriptors.get(ruleId).dependencies()))
				.toList();
			if (ready.isEmpty()) {
				throw new IllegalStateException("The rule catalog contains a dependency cycle: "
						+ remaining + ".");
			}
			resolved.addAll(ready);
			remaining.removeAll(ready);
		}
	}
}
