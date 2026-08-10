package dev.siteprobe.api.rules;

import java.util.List;

import dev.siteprobe.api.rules.EvaluatedFinding.Category;
import dev.siteprobe.api.rules.EvaluatedFinding.Level;
import dev.siteprobe.api.rules.Finding.Classification;
import dev.siteprobe.api.rules.Finding.Severity;

public record RuleDescriptor(
		String ruleId,
		String version,
		Category category,
		Classification classification,
		Severity defaultSeverity,
		Level defaultImpact,
		Level defaultEffort,
		String scope,
		List<String> requiredFacts,
		List<String> optionalFacts,
		List<String> dependencies,
		String scoreFamily,
		List<String> references,
		List<String> fixTemplates,
		String titleSimple,
		String descriptionSimple,
		String titleDeveloper,
		String descriptionDeveloper,
		String recommendation) {

	public RuleDescriptor {
		requiredFacts = List.copyOf(requiredFacts);
		optionalFacts = List.copyOf(optionalFacts);
		dependencies = List.copyOf(dependencies);
		references = List.copyOf(references);
		fixTemplates = List.copyOf(fixTemplates);
	}
}
