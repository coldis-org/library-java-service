package org.coldis.library.service.http;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;

/**
 * One IP address range: a CIDR range ({@code 10.0.0.0/8}, {@code fd00::/8}) or a
 * single address ({@code 192.0.2.1}, {@code ::1}). IPv4-mapped IPv6 addresses
 * ({@code ::ffff:192.0.2.1}) are treated as IPv4, in ranges and in the
 * addresses checked against them.
 */
public class IpAddressRange {

	/**
	 * Bits of an IPv4 address.
	 */
	public static final Integer IPV4_ADDRESS_BITS = 32;

	/**
	 * Bits of an IPv6 address.
	 */
	public static final Integer IPV6_ADDRESS_BITS = 128;

	/**
	 * Bits an IPv4-mapped IPv6 address puts before the IPv4 address.
	 */
	private static final Integer IPV4_MAPPED_PREFIX_BITS = 96;

	/**
	 * Dotted IPv4 literal: four decimal octets, without leading zeros (which some
	 * parsers read as octal).
	 */
	private static final Pattern IPV4_LITERAL_PATTERN = Pattern
			.compile("(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])(\\.(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])){3}");

	/**
	 * One group of an IPv6 literal.
	 */
	private static final Pattern IPV6_GROUP_PATTERN = Pattern.compile("[0-9A-Fa-f]{1,4}");

	/**
	 * Prefix length of a CIDR range.
	 */
	private static final Pattern PREFIX_LENGTH_PATTERN = Pattern.compile("[0-9]{1,3}");

	/**
	 * Network address of the range (host bits cleared).
	 */
	private final byte[] networkAddressBytes;

	/**
	 * Prefix length of the range, in bits.
	 */
	private final Integer prefixLength;

	/**
	 * Text the range was parsed from.
	 */
	private final String addressRangeText;

	/**
	 * Range from its network address and prefix length.
	 *
	 * @param networkAddressBytes Network address (host bits are cleared here).
	 * @param prefixLength        Prefix length, in bits.
	 * @param addressRangeText    Text the range was parsed from.
	 */
	private IpAddressRange(final byte[] networkAddressBytes, final Integer prefixLength, final String addressRangeText) {
		this.networkAddressBytes = IpAddressRange.clearHostBits(networkAddressBytes, prefixLength);
		this.prefixLength = prefixLength;
		this.addressRangeText = addressRangeText;
	}

	/**
	 * Clears the bits after the prefix of an address.
	 *
	 * @param  addressBytes Address.
	 * @param  prefixLength Prefix length, in bits.
	 * @return              A copy of the address with the bits after the prefix
	 *                      cleared.
	 */
	private static byte[] clearHostBits(
			final byte[] addressBytes,
			final Integer prefixLength) {
		final byte[] maskedAddressBytes = Arrays.copyOf(addressBytes, addressBytes.length);
		for (Integer byteIndex = 0; byteIndex < maskedAddressBytes.length; byteIndex++) {
			final Integer prefixBitsInByte = Math.max(0, Math.min(Byte.SIZE, prefixLength - (byteIndex * Byte.SIZE)));
			final Integer byteMask = (0xFF << (Byte.SIZE - prefixBitsInByte)) & 0xFF;
			maskedAddressBytes[byteIndex] = (byte) (maskedAddressBytes[byteIndex] & byteMask);
		}
		return maskedAddressBytes;
	}

	/**
	 * If a text is an IPv4 literal (four decimal octets).
	 *
	 * @param  text Text.
	 * @return      If the text is an IPv4 literal.
	 */
	private static boolean isIpv4Literal(
			final String text) {
		return IpAddressRange.IPV4_LITERAL_PATTERN.matcher(text).matches();
	}

	/**
	 * Counts the 16-bit groups of one side of an IPv6 literal (the text before or
	 * after {@code ::}, or all of it without one).
	 *
	 * @param  ipv6LiteralSide Side of the literal (may be empty).
	 * @param  isLastSide      If the side ends the literal (only that side may end
	 *                             with an IPv4 literal, worth two groups).
	 * @return                 The count of groups, or {@code null} if the side is
	 *                         not valid.
	 */
	private static Integer countIpv6Groups(
			final String ipv6LiteralSide,
			final boolean isLastSide) {
		Integer groupCount = 0;
		if (!ipv6LiteralSide.isEmpty()) {
			final String[] groups = ipv6LiteralSide.split(":", -1);
			for (Integer groupIndex = 0; (groupCount != null) && (groupIndex < groups.length); groupIndex++) {
				final String group = groups[groupIndex];
				final boolean isLastGroup = isLastSide && (groupIndex == (groups.length - 1));
				if (IpAddressRange.IPV6_GROUP_PATTERN.matcher(group).matches()) {
					groupCount = groupCount + 1;
				}
				else if (isLastGroup && IpAddressRange.isIpv4Literal(group)) {
					groupCount = groupCount + 2;
				}
				else {
					groupCount = null;
				}
			}
		}
		return groupCount;
	}

	/**
	 * If a text is an IPv6 literal (without brackets or zone): eight groups, or
	 * fewer with one {@code ::}, the last two of which may be an IPv4 literal.
	 *
	 * @param  text Text.
	 * @return      If the text is an IPv6 literal.
	 */
	private static boolean isIpv6Literal(
			final String text) {
		final Integer compressionIndex = text.indexOf("::");
		boolean isIpv6Literal = false;
		if (text.contains(":") && (compressionIndex == text.lastIndexOf("::"))) {
			if (compressionIndex < 0) {
				final Integer groupCount = IpAddressRange.countIpv6Groups(text, true);
				isIpv6Literal = (groupCount != null) && (groupCount == 8);
			}
			else {
				final Integer leadingGroupCount = IpAddressRange.countIpv6Groups(text.substring(0, compressionIndex), false);
				final Integer trailingGroupCount = IpAddressRange.countIpv6Groups(text.substring(compressionIndex + 2), true);
				isIpv6Literal = (leadingGroupCount != null) && (trailingGroupCount != null) && ((leadingGroupCount + trailingGroupCount) < 8);
			}
		}
		return isIpv6Literal;
	}

	/**
	 * Converts an IPv4-mapped IPv6 address to its IPv4 address.
	 *
	 * @param  address Address.
	 * @return         The IPv4 address, if the address is IPv4-mapped; otherwise
	 *                 the address itself.
	 */
	private static InetAddress unmapIpv4Address(
			final InetAddress address) {
		InetAddress unmappedAddress = address;
		if (address instanceof Inet6Address) {
			final byte[] addressBytes = address.getAddress();
			boolean isIpv4Mapped = (addressBytes[10] == (byte) 0xFF) && (addressBytes[11] == (byte) 0xFF);
			for (Integer byteIndex = 0; byteIndex < 10; byteIndex++) {
				isIpv4Mapped = isIpv4Mapped && (addressBytes[byteIndex] == 0);
			}
			if (isIpv4Mapped) {
				try {
					unmappedAddress = InetAddress.getByAddress(Arrays.copyOfRange(addressBytes, 12, 16));
				}
				catch (final UnknownHostException exception) {
					throw new IllegalStateException("Four bytes are always a valid IPv4 address.", exception);
				}
			}
		}
		return unmappedAddress;
	}

	/**
	 * Parses an IP address literal, without ever looking a name up: the text is
	 * checked to be an IPv4 or IPv6 literal before it is parsed. Surrounding
	 * blanks, brackets ({@code [::1]}) and an IPv6 zone ({@code fe80::1%eth0}) are
	 * left out. An IPv4-mapped IPv6 address comes back as IPv4.
	 *
	 * @param  text Text.
	 * @return      The address, or {@code null} if the text is not an IP address
	 *              literal.
	 */
	public static InetAddress parseIpAddressLiteral(
			final String text) {
		InetAddress address = null;
		if (text != null) {
			String literal = text.strip();
			if (literal.startsWith("[") && literal.endsWith("]")) {
				literal = literal.substring(1, literal.length() - 1);
			}
			final Integer zoneIndex = literal.indexOf('%');
			if (literal.contains(":") && (zoneIndex >= 0)) {
				literal = literal.substring(0, zoneIndex);
			}
			if (IpAddressRange.isIpv4Literal(literal) || IpAddressRange.isIpv6Literal(literal)) {
				try {
					address = IpAddressRange.unmapIpv4Address(InetAddress.getByName(literal));
				}
				catch (final UnknownHostException exception) {
					throw new IllegalStateException("A validated IP address literal could not be parsed: " + literal, exception);
				}
			}
		}
		return address;
	}

	/**
	 * Parses an IP address range: a CIDR range ({@code 10.0.0.0/8}) or a single
	 * address ({@code 192.0.2.1}). Host bits set after the prefix are cleared
	 * ({@code 10.1.2.3/8} is {@code 10.0.0.0/8}). An IPv4-mapped IPv6 range
	 * ({@code ::ffff:10.0.0.0/104}) is read as its IPv4 range.
	 *
	 * @param  addressRange                Address range.
	 * @return                             The range.
	 * @throws IllegalArgumentException If the text is not a valid range.
	 */
	public static IpAddressRange parse(
			final String addressRange) {
		final String addressRangeText = StringUtils.strip(addressRange);
		if (StringUtils.isEmpty(addressRangeText)) {
			throw new IllegalArgumentException("Empty IP address range.");
		}
		final String addressText = StringUtils.substringBefore(addressRangeText, "/");
		final String prefixLengthText = (addressRangeText.contains("/") ? StringUtils.substringAfter(addressRangeText, "/") : null);
		if ((addressText.indexOf('%') >= 0) || addressText.startsWith("[")) {
			throw new IllegalArgumentException("Invalid IP address range (no zone or brackets allowed): " + addressRangeText);
		}
		final InetAddress address = IpAddressRange.parseIpAddressLiteral(addressText);
		if (address == null) {
			throw new IllegalArgumentException("Invalid IP address range (not an IP address literal): " + addressRangeText);
		}
		if ((prefixLengthText != null) && !IpAddressRange.PREFIX_LENGTH_PATTERN.matcher(prefixLengthText).matches()) {
			throw new IllegalArgumentException("Invalid IP address range (prefix length is not a number of up to three digits): " + addressRangeText);
		}
		final boolean isWrittenAsIpv6 = addressText.contains(":");
		final Integer writtenAddressBits = (isWrittenAsIpv6 ? IpAddressRange.IPV6_ADDRESS_BITS : IpAddressRange.IPV4_ADDRESS_BITS);
		final Integer writtenPrefixLength = (prefixLengthText == null ? writtenAddressBits : Integer.valueOf(prefixLengthText));
		if (writtenPrefixLength > writtenAddressBits) {
			throw new IllegalArgumentException(
					"Invalid IP address range (prefix length above " + writtenAddressBits + "): " + addressRangeText);
		}
		final boolean isIpv4Mapped = isWrittenAsIpv6 && (address instanceof Inet4Address);
		if (isIpv4Mapped && (writtenPrefixLength < IpAddressRange.IPV4_MAPPED_PREFIX_BITS)) {
			throw new IllegalArgumentException("Invalid IP address range (an IPv4-mapped range needs a prefix length of at least "
					+ IpAddressRange.IPV4_MAPPED_PREFIX_BITS + "): " + addressRangeText);
		}
		final Integer prefixLength = (isIpv4Mapped ? writtenPrefixLength - IpAddressRange.IPV4_MAPPED_PREFIX_BITS : writtenPrefixLength);
		return new IpAddressRange(address.getAddress(), prefixLength, addressRangeText);
	}

	/**
	 * If the range contains an address. An address of the other family (IPv4 in
	 * an IPv6 range, or the reverse) is not in the range; an IPv4-mapped IPv6
	 * address is checked as IPv4.
	 *
	 * @param  address Address.
	 * @return         If the range contains the address.
	 */
	public boolean contains(
			final InetAddress address) {
		boolean contains = false;
		if (address != null) {
			final byte[] addressBytes = IpAddressRange.unmapIpv4Address(address).getAddress();
			contains = (addressBytes.length == this.networkAddressBytes.length)
					&& Arrays.equals(IpAddressRange.clearHostBits(addressBytes, this.prefixLength), this.networkAddressBytes);
		}
		return contains;
	}

	/**
	 * @see java.lang.Object#toString()
	 */
	@Override
	public String toString() {
		return this.addressRangeText;
	}

}
