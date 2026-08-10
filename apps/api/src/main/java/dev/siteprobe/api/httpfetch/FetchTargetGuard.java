package dev.siteprobe.api.httpfetch;

import dev.siteprobe.api.targetsecurity.ValidatedTarget;

@FunctionalInterface
public interface FetchTargetGuard {

	FetchTargetGuard ALLOW_ALL = target -> { };

	void check(ValidatedTarget target);
}
