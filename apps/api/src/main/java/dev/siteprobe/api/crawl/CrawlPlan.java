package dev.siteprobe.api.crawl;

public record CrawlPlan(
		String requestedUrl,
		int maxPages,
		int maxDepth,
		boolean respectRobots,
		boolean includeSubdomains) {

	public CrawlPlan {
		if (requestedUrl == null || requestedUrl.isBlank()) {
			throw new IllegalArgumentException("The crawl seed URL is required.");
		}
		if (maxPages < 1 || maxDepth < 0) {
			throw new IllegalArgumentException("The crawl page and depth budgets are invalid.");
		}
	}
}
