package dev.siteprobe.api.staticanalysis;

import java.util.List;
import org.springframework.stereotype.Service;

import dev.siteprobe.api.configuration.SiteProbeProperties;
import dev.siteprobe.api.crawl.CrawlResult.CrawledPage;
import dev.siteprobe.api.httpfetch.SecureFetchResult;
import dev.siteprobe.api.observations.dom.StaticDomObservation;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.rules.EvaluatedFinding;

@Service
public class StaticAnalysisService {

	private final StaticHtmlParser parser;
	private final StaticRuleEngine ruleEngine;
	private final StaticAnalysisPersistenceService persistence;
	private final SiteProbeProperties properties;

	public StaticAnalysisService(
			StaticHtmlParser parser,
			StaticRuleEngine ruleEngine,
			StaticAnalysisPersistenceService persistence,
			SiteProbeProperties properties) {
		this.parser = parser;
		this.ruleEngine = ruleEngine;
		this.persistence = persistence;
		this.properties = properties;
	}

	public void analyzeAndPersist(CrawledPage page) {
		SecureFetchResult result = page.fetchResult();
		HttpExchangeObservation http = result.finalObservation();
		StaticDomObservation dom = parser.parse(http);
		List<EvaluatedFinding> findings = ruleEngine.evaluate(
				page.pageId(), properties.rulesetVersion(), result, dom);
		persistence.persist(
				page.pageId(),
				page.requestedUrl(),
				http.observationId(),
				dom,
				findings,
				page.depth(),
				page.sourceType().name());
	}
}
