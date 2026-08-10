package dev.siteprobe.api.crawl;

record DiscoveredLink(
		String targetUrl,
		String rel,
		String anchorTextHash,
		int position,
		boolean followable,
		LinkKind kind,
		boolean primaryNavigation,
		String targetFragmentHash,
		int priority) {

	enum LinkKind {
		ANCHOR,
		CANONICAL,
		HTTP_HEADER
	}
}
