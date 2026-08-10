package dev.siteprobe.api.staticanalysis;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.observations.dom.StaticDomObservation;
import dev.siteprobe.api.rules.EvaluatedFinding;
import dev.siteprobe.api.rules.EvaluatedFinding.Evidence;
import dev.siteprobe.api.rules.EvaluatedFinding.EvidenceType;
import dev.siteprobe.api.rules.EvaluatedFinding.Level;
import dev.siteprobe.api.rules.Finding.Classification;
import dev.siteprobe.api.rules.Finding.Severity;
import dev.siteprobe.api.rules.RuleCatalog;
import dev.siteprobe.api.rules.RuleContext;
import dev.siteprobe.api.rules.RuleDescriptor;
import dev.siteprobe.api.rules.RuleEvaluation;
import dev.siteprobe.api.rules.StaticRuleImplementations;

@Component
public class StaticRuleEngine {

	private final List<RuleDescriptor> descriptors;
	private final StaticRuleImplementations implementations;

	public StaticRuleEngine(RuleCatalog catalog, StaticRuleImplementations implementations) {
		this.descriptors = catalog.descriptors().stream()
			.filter(descriptor -> descriptor.scope().equals("PAGE"))
			.toList();
		this.implementations = implementations;
		Set<String> descriptorIds = descriptors.stream().map(RuleDescriptor::ruleId)
			.collect(java.util.stream.Collectors.toUnmodifiableSet());
		if (!descriptorIds.equals(implementations.ruleIds())) {
			Set<String> missing = new java.util.HashSet<>(descriptorIds);
			missing.removeAll(implementations.ruleIds());
			Set<String> orphaned = new java.util.HashSet<>(implementations.ruleIds());
			orphaned.removeAll(descriptorIds);
			throw new IllegalStateException("Rule catalog/implementation mismatch; missing="
					+ missing + ", orphaned=" + orphaned + ".");
		}
	}

	public List<EvaluatedFinding> evaluate(
			UUID pageId,
			String rulesetVersion,
			SecureFetchResult fetch,
			StaticDomObservation dom) {
		RuleContext context = RuleContext.of(fetch, dom);
		Map<String, RuleDescriptor> unresolved = new LinkedHashMap<>();
		descriptors.forEach(descriptor -> unresolved.put(descriptor.ruleId(), descriptor));
		Map<String, Classification> outcomes = new HashMap<>();
		List<EvaluatedFinding> findings = new ArrayList<>();

		while (!unresolved.isEmpty()) {
			int before = unresolved.size();
			for (RuleDescriptor descriptor : List.copyOf(unresolved.values())) {
				if (!outcomes.keySet().containsAll(descriptor.dependencies())) {
					continue;
				}
				RuleEvaluation evaluation = evaluate(descriptor, context, outcomes);
				EvaluatedFinding finding = finding(pageId, rulesetVersion, context, descriptor, evaluation);
				findings.add(finding);
				outcomes.put(descriptor.ruleId(), finding.classification());
				unresolved.remove(descriptor.ruleId());
			}
			if (unresolved.size() == before) {
				throw new IllegalStateException("The rule catalog contains a dependency cycle: "
						+ unresolved.keySet() + ".");
			}
		}
		return List.copyOf(findings);
	}

	private RuleEvaluation evaluate(
			RuleDescriptor descriptor,
			RuleContext context,
			Map<String, Classification> outcomes) {
		List<String> missingFacts = descriptor.requiredFacts().stream()
			.filter(fact -> !context.availableFacts().contains(fact))
			.toList();
		if (!missingFacts.isEmpty()) {
			return RuleEvaluation.classified(Classification.NOT_APPLICABLE,
					"Required facts are unavailable: " + String.join(", ", missingFacts) + ".",
					List.of(fallbackEvidence(context)));
		}
		boolean blockedByDependency = descriptor.dependencies().stream()
			.map(outcomes::get)
			.anyMatch(classification -> classification == Classification.EXECUTION_ERROR
					|| classification == Classification.NOT_APPLICABLE);
		if (blockedByDependency) {
			return RuleEvaluation.classified(Classification.NOT_APPLICABLE,
					"A required rule dependency did not produce usable facts.",
					List.of(fallbackEvidence(context)));
		}
		try {
			return implementations.implementation(descriptor.ruleId()).apply(context);
		}
		catch (RuntimeException exception) {
			return RuleEvaluation.classified(Classification.EXECUTION_ERROR,
					"The rule could not be evaluated safely.", List.of(fallbackEvidence(context)));
		}
	}

	private EvaluatedFinding finding(
			UUID pageId,
			String rulesetVersion,
			RuleContext context,
			RuleDescriptor descriptor,
			RuleEvaluation evaluation) {
		Classification classification = evaluation.classification() != null
				? evaluation.classification()
				: descriptor.classification();
		Severity severity = classification == Classification.PASSED
				|| classification == Classification.NOT_APPLICABLE
				? Severity.INFO : descriptor.defaultSeverity();
		String title = classification == Classification.PASSED
				? "Passed: " + descriptor.titleSimple()
				: descriptor.titleSimple();
		Instant observedAt = context.dom().observedAt();
		return new EvaluatedFinding(
				UUID.randomUUID(), context.http().scanId(), pageId, descriptor.ruleId(), descriptor.version(),
				rulesetVersion, descriptor.category(), classification, severity, Level.HIGH,
				classification == Classification.PASSED ? Level.LOW : descriptor.defaultImpact(),
				descriptor.defaultEffort(), sha256(descriptor.ruleId() + "|" + pageId),
				title, descriptor.descriptionSimple() + " " + evaluation.detail(),
				descriptor.titleDeveloper(), descriptor.descriptionDeveloper() + " " + evaluation.detail(),
				descriptor.recommendation(), context.http().url().toString(), observedAt,
				descriptor.references(), descriptor.fixTemplates(), evaluation.evidence());
	}

	private Evidence fallbackEvidence(RuleContext context) {
		return Evidence.http(context.http().observationId(), context.http().url().toString(),
				EvidenceType.HTTP_EXCHANGE, "Final HTTP observation",
				Map.of("statusCode", context.http().statusCode()));
	}

	private static String sha256(String value) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
				.digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException(exception);
		}
	}
}
