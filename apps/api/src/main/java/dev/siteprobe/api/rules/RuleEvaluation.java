package dev.siteprobe.api.rules;

import java.util.List;

import dev.siteprobe.api.rules.EvaluatedFinding.Evidence;
import dev.siteprobe.api.rules.Finding.Classification;

public record RuleEvaluation(
		boolean passed,
		Classification classification,
		String detail,
		List<Evidence> evidence) {

	public RuleEvaluation {
		evidence = List.copyOf(evidence);
	}

	public static RuleEvaluation passed(String detail, List<Evidence> evidence) {
		return new RuleEvaluation(true, Classification.PASSED, detail, evidence);
	}

	public static RuleEvaluation failed(String detail, List<Evidence> evidence) {
		return new RuleEvaluation(false, null, detail, evidence);
	}

	public static RuleEvaluation classified(
			Classification classification, String detail, List<Evidence> evidence) {
		return new RuleEvaluation(false, classification, detail, evidence);
	}
}
