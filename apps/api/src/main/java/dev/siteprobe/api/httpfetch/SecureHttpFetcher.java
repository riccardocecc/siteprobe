package dev.siteprobe.api.httpfetch;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import dev.siteprobe.api.configuration.SiteProbeProperties;
import dev.siteprobe.api.observations.http.HttpExchangeObservation;
import dev.siteprobe.api.observations.tls.TlsObservation;
import dev.siteprobe.api.scan.domain.ScanId;
import dev.siteprobe.api.targetsecurity.TargetPolicyException;
import dev.siteprobe.api.targetsecurity.TargetUrlPolicy;
import dev.siteprobe.api.targetsecurity.ValidatedTarget;

@Component
public final class SecureHttpFetcher {

	private final TargetUrlPolicy targetUrlPolicy;
	private final HttpTransport httpTransport;
	private final int maxRedirects;

	@Autowired
	public SecureHttpFetcher(
			TargetUrlPolicy targetUrlPolicy,
			HttpTransport httpTransport,
			SiteProbeProperties properties) {
		this(targetUrlPolicy, httpTransport, properties.fetch().maxRedirects());
	}

	SecureHttpFetcher(
			TargetUrlPolicy targetUrlPolicy,
			HttpTransport httpTransport,
			int maxRedirects) {
		this.targetUrlPolicy = targetUrlPolicy;
		this.httpTransport = httpTransport;
		this.maxRedirects = maxRedirects;
	}

	public SecureFetchResult fetch(ScanId scanId, String rawUrl) {
		return fetch(scanId, rawUrl, FetchPurpose.PAGE, FetchTargetGuard.ALLOW_ALL);
	}

	public SecureFetchResult fetch(ScanId scanId, String rawUrl, FetchPurpose purpose) {
		return fetch(scanId, rawUrl, purpose, FetchTargetGuard.ALLOW_ALL);
	}

	public SecureFetchResult fetch(
			ScanId scanId,
			String rawUrl,
			FetchPurpose purpose,
			FetchTargetGuard guard) {
		ValidatedTarget currentTarget = targetUrlPolicy.validate(rawUrl);
		List<HttpExchangeObservation> observations = new ArrayList<>();
		List<TlsObservation> tlsObservations = new ArrayList<>();
		Set<String> visited = new HashSet<>();
		int redirectsFollowed = 0;

		while (true) {
			checkCancellation(observations, tlsObservations);
			try {
				guard.check(currentTarget);
			}
			catch (FetchTargetRejectedException exception) {
				throw new SecureFetchException(
						SecureFetchErrorCode.CRAWL_POLICY_REJECTED,
						exception.getMessage(),
						observations,
						tlsObservations,
						exception);
			}
			String fingerprint = currentTarget.normalizedUri().toString();
			if (!visited.add(fingerprint)) {
				throw new SecureFetchException(
						SecureFetchErrorCode.REDIRECT_LOOP,
						"The redirect chain contains a loop.",
						observations,
						tlsObservations);
			}

			HttpTransportResponse response;
			try {
				response = httpTransport.execute(currentTarget, purpose);
			}
			catch (HttpTransportException exception) {
				throw new SecureFetchException(
						SecureFetchErrorCode.TRANSPORT_FAILURE,
						"The HTTP transport failed.",
						observations,
						tlsObservations,
						exception);
			}

			int hopIndex = observations.size();
			observations.add(HttpObservationFactory.create(
					scanId,
					hopIndex,
					currentTarget,
					response));
			TlsObservationFactory.create(scanId, hopIndex, currentTarget, response)
				.ifPresent(tlsObservations::add);

			if (!isRedirect(response.statusCode())) {
				return new SecureFetchResult(observations, tlsObservations, currentTarget);
			}

			String location = response.firstHeader("Location").orElse(null);
			if (location == null || location.isBlank()) {
				return new SecureFetchResult(observations, tlsObservations, currentTarget);
			}
			if (redirectsFollowed >= maxRedirects) {
				throw new SecureFetchException(
						SecureFetchErrorCode.REDIRECT_LIMIT_REACHED,
						"The redirect budget was exhausted.",
						observations,
						tlsObservations);
			}

			try {
				currentTarget = targetUrlPolicy.validateRedirect(currentTarget, location);
			}
			catch (TargetPolicyException exception) {
				throw new SecureFetchException(
						SecureFetchErrorCode.REDIRECT_REJECTED,
						"The redirect target was rejected by policy.",
						observations,
						tlsObservations,
						exception);
			}
			redirectsFollowed++;
		}
	}

	private static void checkCancellation(
			List<HttpExchangeObservation> observations,
			List<TlsObservation> tlsObservations) {
		if (Thread.currentThread().isInterrupted()) {
			throw new SecureFetchException(
					SecureFetchErrorCode.CANCELLED,
					"The fetch was cancelled.",
					observations,
					tlsObservations);
		}
	}

	private static boolean isRedirect(int statusCode) {
		return statusCode == 301
				|| statusCode == 302
				|| statusCode == 303
				|| statusCode == 307
				|| statusCode == 308;
	}
}
