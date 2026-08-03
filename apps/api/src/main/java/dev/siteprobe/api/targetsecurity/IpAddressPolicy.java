package dev.siteprobe.api.targetsecurity;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

final class IpAddressPolicy {

	private IpAddressPolicy() {
	}

	static boolean isPublic(InetAddress address) {
		if (address.isAnyLocalAddress()
				|| address.isLoopbackAddress()
				|| address.isLinkLocalAddress()
				|| address.isSiteLocalAddress()
				|| address.isMulticastAddress()) {
			return false;
		}
		if (address instanceof Inet4Address) {
			return isPublicIpv4(address.getAddress());
		}
		if (address instanceof Inet6Address) {
			return isPublicIpv6(address.getAddress());
		}
		return false;
	}

	private static boolean isPublicIpv4(byte[] bytes) {
		int value = (unsigned(bytes[0]) << 24)
				| (unsigned(bytes[1]) << 16)
				| (unsigned(bytes[2]) << 8)
				| unsigned(bytes[3]);

		return !inIpv4Subnet(value, 0x00000000, 8)
				&& !inIpv4Subnet(value, 0x0A000000, 8)
				&& !inIpv4Subnet(value, 0x64400000, 10)
				&& !inIpv4Subnet(value, 0x7F000000, 8)
				&& !inIpv4Subnet(value, 0xA9FE0000, 16)
				&& !inIpv4Subnet(value, 0xAC100000, 12)
				&& !inIpv4Subnet(value, 0xC0000000, 24)
				&& !inIpv4Subnet(value, 0xC0000200, 24)
				&& !inIpv4Subnet(value, 0xC0586300, 24)
				&& !inIpv4Subnet(value, 0xC0A80000, 16)
				&& !inIpv4Subnet(value, 0xC6120000, 15)
				&& !inIpv4Subnet(value, 0xC6336400, 24)
				&& !inIpv4Subnet(value, 0xCB007100, 24)
				&& !inIpv4Subnet(value, 0xE0000000, 4)
				&& !inIpv4Subnet(value, 0xF0000000, 4);
	}

	private static boolean isPublicIpv6(byte[] bytes) {
		return isGlobalUnicast(bytes)
				&& !isIpv4Compatible(bytes)
				&& !isDiscardOnly(bytes)
				&& !isNat64WellKnown(bytes)
				&& !isNat64LocalUse(bytes)
				&& !isIetfProtocolAssignment(bytes)
				&& !isDocumentation(bytes)
				&& !isSixToFour(bytes)
				&& !isDocumentationV2(bytes)
				&& !isUniqueLocal(bytes)
				&& !isLinkLocal(bytes)
				&& !isDeprecatedSiteLocal(bytes)
				&& unsigned(bytes[0]) != 0xFF;
	}

	private static boolean isGlobalUnicast(byte[] bytes) {
		return (unsigned(bytes[0]) & 0xE0) == 0x20;
	}

	private static boolean isIpv4Compatible(byte[] bytes) {
		return allZero(bytes, 0, 12);
	}

	private static boolean isDiscardOnly(byte[] bytes) {
		return unsigned(bytes[0]) == 0x01
				&& unsigned(bytes[1]) == 0x00
				&& allZero(bytes, 2, 8);
	}

	private static boolean isNat64WellKnown(byte[] bytes) {
		return unsigned(bytes[0]) == 0x00
				&& unsigned(bytes[1]) == 0x64
				&& unsigned(bytes[2]) == 0xFF
				&& unsigned(bytes[3]) == 0x9B
				&& allZero(bytes, 4, 12);
	}

	private static boolean isNat64LocalUse(byte[] bytes) {
		return unsigned(bytes[0]) == 0x00
				&& unsigned(bytes[1]) == 0x64
				&& unsigned(bytes[2]) == 0xFF
				&& unsigned(bytes[3]) == 0x9B
				&& unsigned(bytes[4]) == 0x00
				&& unsigned(bytes[5]) == 0x01;
	}

	private static boolean isIetfProtocolAssignment(byte[] bytes) {
		return unsigned(bytes[0]) == 0x20
				&& unsigned(bytes[1]) == 0x01
				&& (unsigned(bytes[2]) & 0xFE) == 0;
	}

	private static boolean isDocumentation(byte[] bytes) {
		return unsigned(bytes[0]) == 0x20
				&& unsigned(bytes[1]) == 0x01
				&& unsigned(bytes[2]) == 0x0D
				&& unsigned(bytes[3]) == 0xB8;
	}

	private static boolean isSixToFour(byte[] bytes) {
		return unsigned(bytes[0]) == 0x20 && unsigned(bytes[1]) == 0x02;
	}

	private static boolean isDocumentationV2(byte[] bytes) {
		return unsigned(bytes[0]) == 0x3F
				&& unsigned(bytes[1]) == 0xFF
				&& (unsigned(bytes[2]) & 0xF0) == 0;
	}

	private static boolean isUniqueLocal(byte[] bytes) {
		return (unsigned(bytes[0]) & 0xFE) == 0xFC;
	}

	private static boolean isLinkLocal(byte[] bytes) {
		return unsigned(bytes[0]) == 0xFE && (unsigned(bytes[1]) & 0xC0) == 0x80;
	}

	private static boolean isDeprecatedSiteLocal(byte[] bytes) {
		return unsigned(bytes[0]) == 0xFE && (unsigned(bytes[1]) & 0xC0) == 0xC0;
	}

	private static boolean inIpv4Subnet(int address, int network, int prefixLength) {
		int mask = -1 << (32 - prefixLength);
		return (address & mask) == (network & mask);
	}

	private static boolean allZero(byte[] bytes, int startInclusive, int endExclusive) {
		for (int index = startInclusive; index < endExclusive; index++) {
			if (bytes[index] != 0) {
				return false;
			}
		}
		return true;
	}

	private static int unsigned(byte value) {
		return Byte.toUnsignedInt(value);
	}
}
