package dev.siteprobe.api.staticanalysis;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import dev.siteprobe.api.configuration.SiteProbeProperties;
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

	public void analyzeAndPersist(SecureFetchResult result) {
		HttpExchangeObservation http = result.finalObservation();
		UUID pageId = UUID.randomUUID();
		StaticDomObservation dom = parser.parse(http);
		List<EvaluatedFinding> findings = ruleEngine.evaluate(
				pageId, properties.rulesetVersion(), result, dom);
		persistence.persist(
				pageId,
				result.observations().getFirst().url().toString(),
				http.observationId(),
				dom,
				findings);
	}
}
