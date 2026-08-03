package dev.siteprobe.api.staticanalysis;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import dev.siteprobe.api.observations.dom.DomNodeEvidence;
import dev.siteprobe.api.observations.dom.StaticDomObservation;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.rules.EvaluatedFinding;
import dev.siteprobe.api.rules.EvaluatedFinding.Category;
import dev.siteprobe.api.rules.EvaluatedFinding.Evidence;
import dev.siteprobe.api.rules.EvaluatedFinding.EvidenceType;
import dev.siteprobe.api.rules.EvaluatedFinding.Level;
import dev.siteprobe.api.rules.Finding.Classification;
import dev.siteprobe.api.rules.Finding.Severity;

@Component
public class StaticRuleEngine {

	private static final String RULE_VERSION = "1.0.0";

	public List<EvaluatedFinding> evaluate(
			UUID pageId,
			String rulesetVersion,
			HttpExchangeObservation http,
			StaticDomObservation dom) {
		return List.of(
				evaluateHttpStatus(pageId, rulesetVersion, http),
				evaluateContentType(pageId, rulesetVersion, http),
				evaluateCsp(pageId, rulesetVersion, http),
				evaluateLang(pageId, rulesetVersion, dom),
				evaluateTitle(pageId, rulesetVersion, dom),
				evaluateH1(pageId, rulesetVersion, dom));
	}

	private EvaluatedFinding evaluateHttpStatus(UUID pageId, String rulesetVersion, HttpExchangeObservation http) {
		boolean passed = http.statusCode() >= 200 && http.statusCode() < 400;
		return finding(pageId, rulesetVersion, http, "infra.http.status-unexpected", Category.INFRASTRUCTURE,
				passed, Classification.ERROR, Severity.HIGH, Level.HIGH, Level.LOW,
				"HTTP status is acceptable", "The final response returned an unexpected HTTP status",
				"The final URL returned status " + http.statusCode() + ".",
				"Ensure the canonical page returns a successful HTTP response.",
				Evidence.http(http.observationId(), http.url().toString(), EvidenceType.HTTP_EXCHANGE,
						"HTTP status " + http.statusCode(), Map.of("statusCode", http.statusCode())));
	}

	private EvaluatedFinding evaluateContentType(UUID pageId, String rulesetVersion, HttpExchangeObservation http) {
		String value = header(http, "Content-Type");
		boolean passed = value != null && (value.toLowerCase(Locale.ROOT).startsWith("text/html")
				|| value.toLowerCase(Locale.ROOT).startsWith("application/xhtml+xml"));
		return finding(pageId, rulesetVersion, http, "infra.http.content-type-not-html", Category.INFRASTRUCTURE,
				passed, Classification.ERROR, Severity.MEDIUM, Level.HIGH, Level.LOW,
				"HTML content type is declared", "The response does not declare an HTML content type",
				value == null ? "Content-Type is missing." : "Content-Type is " + value + ".",
				"Return the page with Content-Type: text/html and the correct charset.",
				Evidence.http(http.observationId(), http.url().toString(), EvidenceType.HTTP_HEADER,
						value == null ? "Content-Type: not present" : "Content-Type: " + value,
						Map.of("header", "Content-Type", "present", value != null)));
	}

	private EvaluatedFinding evaluateCsp(UUID pageId, String rulesetVersion, HttpExchangeObservation http) {
		String value = header(http, "Content-Security-Policy");
		boolean passed = value != null && !value.isBlank();
		return finding(pageId, rulesetVersion, http, "security.csp.missing", Category.SECURITY,
				passed, Classification.WARNING, Severity.MEDIUM, Level.HIGH, Level.MEDIUM,
				"Content Security Policy is present", "Content Security Policy is missing",
				passed ? "The response includes a Content-Security-Policy header." : "No CSP header was observed.",
				"Define and deploy a restrictive Content-Security-Policy header.",
				Evidence.http(http.observationId(), http.url().toString(), EvidenceType.HTTP_HEADER,
						passed ? "Content-Security-Policy: present" : "Content-Security-Policy: not present",
						Map.of("header", "Content-Security-Policy", "present", passed)));
	}

	private EvaluatedFinding evaluateLang(UUID pageId, String rulesetVersion, StaticDomObservation dom) {
		boolean passed = dom.language() != null;
		return finding(pageId, rulesetVersion, dom, "a11y.document.lang-missing", Category.ACCESSIBILITY,
				passed, Classification.ERROR, Severity.MEDIUM, Level.HIGH, Level.LOW,
				"Document language is declared", "Document language is missing",
				passed ? "The html element declares lang=" + dom.language() + "." : "The html element has no usable lang attribute.",
				"Set a valid lang attribute on the html element.", dom.htmlEvidence());
	}

	private EvaluatedFinding evaluateTitle(UUID pageId, String rulesetVersion, StaticDomObservation dom) {
		boolean passed = dom.title() != null;
		return finding(pageId, rulesetVersion, dom, "a11y.document.title-missing", Category.ACCESSIBILITY,
				passed, Classification.ERROR, Severity.MEDIUM, Level.HIGH, Level.LOW,
				"Document title is present", "Document title is missing",
				passed ? "The page has a non-empty title." : "No non-empty title element was found.",
				"Add a concise, unique title element inside head.", dom.titleEvidence());
	}

	private EvaluatedFinding evaluateH1(UUID pageId, String rulesetVersion, StaticDomObservation dom) {
		boolean passed = dom.h1Count() > 0;
		return finding(pageId, rulesetVersion, dom, "a11y.heading.h1-missing", Category.ACCESSIBILITY,
				passed, Classification.WARNING, Severity.LOW, Level.MEDIUM, Level.LOW,
				"Primary heading is present", "Primary heading is missing",
				passed ? "The page contains " + dom.h1Count() + " h1 element(s)." : "The page contains no h1 element.",
				"Add an h1 that identifies the page's primary topic.", dom.bodyEvidence());
	}

	private EvaluatedFinding finding(
			UUID pageId, String rulesetVersion, HttpExchangeObservation http, String ruleId, Category category,
			boolean passed, Classification failedClassification, Severity failedSeverity, Level confidence,
			Level effort, String passedTitle, String failedTitle, String description,
			String recommendation, Evidence evidence) {
		return build(pageId, rulesetVersion, http.scanId(), http.url().toString(), http.observedAt(),
				ruleId, category, passed, failedClassification, failedSeverity, confidence, effort,
				passedTitle, failedTitle, description, recommendation, evidence);
	}

	private EvaluatedFinding finding(
			UUID pageId, String rulesetVersion, StaticDomObservation dom, String ruleId, Category category,
			boolean passed, Classification failedClassification, Severity failedSeverity, Level confidence,
			Level effort, String passedTitle, String failedTitle, String description,
			String recommendation, DomNodeEvidence node) {
		return build(pageId, rulesetVersion, dom.scanId(), dom.url().toString(), dom.observedAt(),
				ruleId, category, passed, failedClassification, failedSeverity, confidence, effort,
				passedTitle, failedTitle, description, recommendation,
				Evidence.dom(dom.observationId(), dom.url().toString(), node));
	}

	private EvaluatedFinding build(
			UUID pageId, String rulesetVersion, dev.siteprobe.api.scan.domain.ScanId scanId, String url,
			Instant observedAt, String ruleId, Category category, boolean passed,
			Classification failedClassification, Severity failedSeverity, Level confidence, Level effort,
			String passedTitle, String failedTitle, String description, String recommendation, Evidence evidence) {
		Classification classification = passed ? Classification.PASSED : failedClassification;
		Severity severity = passed ? Severity.INFO : failedSeverity;
		String title = passed ? passedTitle : failedTitle;
		return new EvaluatedFinding(
				UUID.randomUUID(), scanId, pageId, ruleId, RULE_VERSION, rulesetVersion, category,
				classification, severity, confidence, passed ? Level.LOW : confidence, effort,
				sha256(ruleId + "|" + pageId + "|" + classification),
				title, description, title, description, recommendation, url, observedAt, evidence);
	}

	private static String header(HttpExchangeObservation http, String name) {
		return http.headers().stream()
			.filter(header -> header.name().equalsIgnoreCase(name))
			.map(header -> header.value().strip())
			.filter(value -> !value.isEmpty())
			.findFirst()
			.orElse(null);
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
