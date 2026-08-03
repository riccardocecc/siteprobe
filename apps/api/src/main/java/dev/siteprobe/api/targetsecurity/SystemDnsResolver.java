package dev.siteprobe.api.targetsecurity;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;

import org.springframework.stereotype.Component;

@Component
final class SystemDnsResolver implements DnsResolver {

	@Override
	public List<InetAddress> resolve(String asciiHost) throws UnknownHostException {
		return List.copyOf(Arrays.asList(InetAddress.getAllByName(asciiHost)));
	}
}
