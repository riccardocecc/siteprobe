package dev.siteprobe.api.rules;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import org.springframework.stereotype.Component;

import dev.siteprobe.api.observations.dom.DomNodeEvidence;
import dev.siteprobe.api.rules.EvaluatedFinding.Evidence;
import dev.siteprobe.api.rules.EvaluatedFinding.EvidenceType;
import dev.siteprobe.api.rules.Finding.Classification;

@Component
public class StaticRuleImplementations {

	private final Map<String, Function<RuleContext, RuleEvaluation>> rules;

	public StaticRuleImplementations() {
		Map<String, Function<RuleContext, RuleEvaluation>> values = new LinkedHashMap<>();
		values.put("infra.http.status-client-error", context -> status(context, 400, 500));
		values.put("infra.http.status-server-error", context -> status(context, 500, 600));
		values.put("infra.http.status-unexpected", this::unexpectedStatus);
		values.put("infra.http.content-type-not-html", this::htmlContentType);
		values.put("infra.redirect.chain-long", this::redirectChainLong);
		values.put("infra.redirect.https-downgrade", this::httpsDowngrade);
		values.put("security.hsts.missing", context -> missingHttpsHeader(context,
				"Strict-Transport-Security"));
		values.put("security.csp.missing", this::cspMissing);
		values.put("security.xcto.missing", context -> missingHeader(context, "X-Content-Type-Options"));
		values.put("security.referrer-policy.missing", context -> missingHeader(context, "Referrer-Policy"));
		values.put("security.mixed-content.static", this::mixedContent);
		values.put("perf.html.size-large", this::htmlSizeLarge);
		values.put("perf.script.count-high", context -> countThreshold(context, context.dom().scriptCount(), 15,
				"script elements", context.dom().bodyEvidence()));
		values.put("perf.script.blocking-head", context -> nodeFailures(context,
				context.dom().blockingHeadScripts(), "No blocking head scripts were found.",
				context.dom().blockingHeadScripts().size() + " blocking head script(s) were found."));
		values.put("perf.image.dimensions-missing", context -> nodeFailures(context,
				context.dom().imagesMissingDimensions(), "Every image declares dimensions.",
				context.dom().imagesMissingDimensions().size() + " image(s) do not declare width and height."));
		values.put("a11y.document.lang-missing", context -> present(context, context.dom().language(),
				"The document language is declared.", "The html element has no usable lang attribute.",
				context.dom().htmlEvidence()));
		values.put("a11y.document.title-missing", context -> present(context, context.dom().title(),
				"The document title is present.", "No non-empty title element was found.",
				context.dom().titleEvidence()));
		values.put("a11y.viewport.zoom-disabled", this::zoomDisabled);
		values.put("a11y.image.alt-missing", context -> nodeFailures(context,
				context.dom().imagesMissingAlt(), "Every image has an alt attribute.",
				context.dom().imagesMissingAlt().size() + " image(s) have no alt attribute."));
		values.put("a11y.heading.h1-missing", context -> countMinimum(context, context.dom().h1Count(), 1,
				"The page has a primary heading.", "The page contains no h1 element.", context.dom().bodyEvidence()));
		values.put("a11y.heading.multiple-h1-review", this::multipleH1);
		values.put("seo.title.missing", context -> present(context, context.dom().title(),
				"The SEO title is present.", "No non-empty title element was found.", context.dom().titleEvidence()));
		values.put("seo.description.missing", context -> present(context, context.dom().metaDescription(),
				"The meta description is present.", "No non-empty meta description was found.", context.dom().htmlEvidence()));
		values.put("seo.canonical.missing", this::canonicalMissing);
		values.put("seo.canonical.multiple", this::canonicalMultiple);
		values.put("seo.canonical.relative", this::canonicalRelative);
		values.put("seo.robots.noindex", this::robotsNoindex);
		this.rules = Map.copyOf(values);
	}

	public Function<RuleContext, RuleEvaluation> implementation(String ruleId) {
		return rules.get(ruleId);
	}

	public java.util.Set<String> ruleIds() {
		return rules.keySet();
	}

	private RuleEvaluation status(RuleContext context, int lower, int upper) {
		int status = context.http().statusCode();
		return outcome(status < lower || status >= upper,
				"HTTP status " + status + " is outside this failure class.",
				"The final response returned HTTP status " + status + ".", http(context, "HTTP status " + status));
	}

	private RuleEvaluation unexpectedStatus(RuleContext context) {
		int status = context.http().statusCode();
		boolean unexpected = status < 200 || (status >= 300 && status < 400) || status == 204;
		return outcome(!unexpected, "The final HTTP status is appropriate for an HTML page.",
				"The final response returned unexpected HTTP status " + status + ".",
				http(context, "HTTP status " + status));
	}

	private RuleEvaluation htmlContentType(RuleContext context) {
		String value = context.header("Content-Type");
		boolean html = value != null && (value.toLowerCase(Locale.ROOT).startsWith("text/html")
				|| value.toLowerCase(Locale.ROOT).startsWith("application/xhtml+xml"));
		return outcome(html, "The response declares an HTML content type.",
				value == null ? "Content-Type is missing." : "Content-Type is " + value + ".",
				header(context, "Content-Type", value != null));
	}

	private RuleEvaluation redirectChainLong(RuleContext context) {
		int redirects = context.fetch().observations().size() - 1;
		return outcome(redirects <= 2, "The redirect chain is within budget.",
				"The request crossed " + redirects + " redirects.", http(context, "Redirect count " + redirects));
	}

	private RuleEvaluation httpsDowngrade(RuleContext context) {
		boolean downgrade = false;
		for (int index = 1; index < context.fetch().observations().size(); index++) {
			URI before = context.fetch().observations().get(index - 1).url();
			URI after = context.fetch().observations().get(index).url();
			downgrade |= "https".equalsIgnoreCase(before.getScheme()) && "http".equalsIgnoreCase(after.getScheme());
		}
		return outcome(!downgrade, "No HTTPS downgrade was observed.",
				"The redirect chain downgrades from HTTPS to HTTP.", http(context, "Redirect chain inspected"));
	}

	private RuleEvaluation missingHttpsHeader(RuleContext context, String name) {
		if (!"https".equalsIgnoreCase(context.http().url().getScheme())) {
			return RuleEvaluation.classified(Classification.NOT_APPLICABLE,
					"The final page is not HTTPS.", List.of(http(context, "Final scheme is not HTTPS")));
		}
		return missingHeader(context, name);
	}

	private RuleEvaluation missingHeader(RuleContext context, String name) {
		boolean present = context.header(name) != null;
		return outcome(present, name + " is present.", name + " is missing.", header(context, name, present));
	}

	private RuleEvaluation cspMissing(RuleContext context) {
		boolean headerPresent = context.header("Content-Security-Policy") != null;
		if (headerPresent) {
			return RuleEvaluation.passed("An enforced Content Security Policy header is present.",
					List.of(header(context, "Content-Security-Policy", true)));
		}
		if (context.dom().metaCsp() != null) {
			return RuleEvaluation.passed("An enforced Content Security Policy meta policy is present.",
					List.of(dom(context, context.dom().metaCspEvidence())));
		}
		return RuleEvaluation.failed("No enforced CSP header or meta policy was observed.", List.of(
				header(context, "Content-Security-Policy", false),
				dom(context, context.dom().metaCspEvidence())));
	}

	private RuleEvaluation mixedContent(RuleContext context) {
		if (!"https".equalsIgnoreCase(context.http().url().getScheme())) {
			return RuleEvaluation.classified(Classification.NOT_APPLICABLE,
					"Mixed content applies only to HTTPS pages.", List.of(http(context, "Final scheme is HTTP")));
		}
		return nodeFailures(context, context.dom().mixedContent(), "No static mixed content was found.",
				context.dom().mixedContent().size() + " HTTP resource(s) are referenced by an HTTPS page.");
	}

	private RuleEvaluation htmlSizeLarge(RuleContext context) {
		int size = context.http().body().length;
		return outcome(size <= 512_000, "The captured HTML is within the 500 KB threshold.",
				"The captured HTML is " + size + " bytes.", http(context, "Captured HTML bytes " + size));
	}

	private RuleEvaluation countThreshold(RuleContext context, int count, int threshold, String label,
			DomNodeEvidence node) {
		return outcome(count <= threshold, "The page has " + count + " " + label + ".",
				"The page has " + count + " " + label + ", above the threshold of " + threshold + ".",
				dom(context, node));
	}

	private RuleEvaluation countMinimum(RuleContext context, int count, int minimum, String pass,
			String failure, DomNodeEvidence node) {
		return outcome(count >= minimum, pass, failure, dom(context, node));
	}

	private RuleEvaluation present(RuleContext context, String value, String pass, String failure,
			DomNodeEvidence node) {
		return outcome(value != null && !value.isBlank(), pass, failure, dom(context, node));
	}

	private RuleEvaluation zoomDisabled(RuleContext context) {
		String viewport = context.dom().viewport();
		String lower = viewport == null ? "" : viewport.toLowerCase(Locale.ROOT).replace(" ", "");
		boolean disabled = lower.contains("user-scalable=no") || lower.contains("maximum-scale=1");
		return outcome(!disabled, "The viewport does not disable zoom.",
				"The viewport restricts user zoom.", dom(context, context.dom().htmlEvidence()));
	}

	private RuleEvaluation multipleH1(RuleContext context) {
		if (context.dom().h1Count() <= 1) {
			return RuleEvaluation.passed("The page has at most one h1 element.",
					List.of(dom(context, context.dom().bodyEvidence())));
		}
		return RuleEvaluation.classified(Classification.MANUAL_REVIEW,
				"The page has " + context.dom().h1Count() + " h1 elements; review the document outline.",
				dom(context, context.dom().h1Evidence()));
	}

	private RuleEvaluation canonicalMissing(RuleContext context) {
		return outcome(!context.dom().canonicalUrls().isEmpty(), "A canonical link is present.",
				"No canonical link was found.", dom(context, context.dom().htmlEvidence()));
	}

	private RuleEvaluation canonicalMultiple(RuleContext context) {
		return outcome(context.dom().canonicalUrls().size() <= 1, "At most one canonical link is present.",
				"The page declares " + context.dom().canonicalUrls().size() + " canonical links.",
				dom(context, context.dom().htmlEvidence()));
	}

	private RuleEvaluation canonicalRelative(RuleContext context) {
		boolean relative = context.dom().canonicalUrls().stream().anyMatch(value -> {
			try {
				return !URI.create(value).isAbsolute();
			}
			catch (IllegalArgumentException exception) {
				return false;
			}
		});
		return outcome(!relative, "Canonical URLs are absolute or absent.",
				"At least one canonical URL is relative.", dom(context, context.dom().htmlEvidence()));
	}

	private RuleEvaluation robotsNoindex(RuleContext context) {
		boolean noindex = context.dom().metaRobots() != null
				&& context.dom().metaRobots().toLowerCase(Locale.ROOT).contains("noindex");
		return outcome(!noindex, "No meta robots noindex directive was found.",
				"The page declares a noindex directive.", dom(context, context.dom().htmlEvidence()));
	}

	private RuleEvaluation nodeFailures(RuleContext context, List<DomNodeEvidence> nodes,
			String pass, String failure) {
		return nodes.isEmpty() ? RuleEvaluation.passed(pass, List.of(dom(context, context.dom().bodyEvidence())))
				: RuleEvaluation.failed(failure, dom(context, nodes));
	}

	private RuleEvaluation outcome(boolean passed, String pass, String failure, Evidence evidence) {
		return passed ? RuleEvaluation.passed(pass, List.of(evidence))
				: RuleEvaluation.failed(failure, List.of(evidence));
	}

	private Evidence http(RuleContext context, String excerpt) {
		return Evidence.http(context.http().observationId(), context.http().url().toString(),
				EvidenceType.HTTP_EXCHANGE, excerpt, Map.of("statusCode", context.http().statusCode()));
	}

	private Evidence header(RuleContext context, String name, boolean present) {
		return Evidence.http(context.http().observationId(), context.http().url().toString(),
				EvidenceType.HTTP_HEADER, name + (present ? ": present" : ": not present"),
				Map.of("header", name, "present", present));
	}

	private Evidence dom(RuleContext context, DomNodeEvidence node) {
		return Evidence.dom(context.dom().observationId(), context.dom().url().toString(), node);
	}

	private List<Evidence> dom(RuleContext context, List<DomNodeEvidence> nodes) {
		List<Evidence> evidence = new ArrayList<>();
		for (DomNodeEvidence node : nodes) {
			evidence.add(dom(context, node));
		}
		return List.copyOf(evidence);
	}
}
