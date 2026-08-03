package dev.siteprobe.api.targetsecurity;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

@FunctionalInterface
public interface DnsResolver {

	List<InetAddress> resolve(String asciiHost) throws UnknownHostException;
}
