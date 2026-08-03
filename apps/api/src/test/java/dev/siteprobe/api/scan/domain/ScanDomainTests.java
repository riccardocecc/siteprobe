package dev.siteprobe.api.scan.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class ScanDomainTests {

	@Test
	void terminalStatusesAreExplicit() {
		assertThat(ScanStatus.COMPLETED.isTerminal()).isTrue();
		assertThat(ScanStatus.PARTIAL.isTerminal()).isTrue();
		assertThat(ScanStatus.FAILED.isTerminal()).isTrue();
		assertThat(ScanStatus.CANCELLED.isTerminal()).isTrue();
		assertThat(ScanStatus.CRAWLING.isTerminal()).isFalse();
	}

	@Test
	void scanConfigRejectsNegativeBudgets() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new ScanConfig(
					ScanProfile.STANDARD,
					25,
					3,
					true,
					false,
					-1,
					3,
					"en-US",
					ScanConfig.Viewport.MOBILE))
			.withMessageContaining("browserPageBudget");
	}
}
