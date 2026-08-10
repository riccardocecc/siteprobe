package dev.siteprobe.api.crawl;

record DiscoveredLink(
		String targetUrl,
		String rel,
		String anchorTextHash,
		int position,
		boolean followable) {
}
