/*
 * Copyright (C) 2026 Brian Lantz
 *
 * This library is free software: you can redistribute it and/or modify it under
 * the terms of the GNU Lesser General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option) any
 * later version.
 *
 * This library is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public License for more
 * details.
 *
 * You should have received a copy of the GNU Lesser General Public License along
 * with this library. If not, see <https://www.gnu.org/licenses/>.
 */
package net.blantz.appcommons;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collection;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Where a request came from. The apps are public only through the reverse proxy, which adds {@value
 * #FORWARDED} to every request it passes on.
 *
 * <p>The owner is whoever asks from the machine the app runs on: a browser there, or a tunnel to
 * it. A request without the proxy's header is not enough (cluster-build#44): every device on the
 * home network can send one, and so can a web page open in a browser at home. Such a request is an
 * ordinary visitor's.
 *
 * <p>Other machines the owner uses can be named, by address: {@code cluster.web.trusted}
 * (cluster-build#69). A request from one of them counts as one from this machine. An address is
 * only as fixed as the home network keeps it, so only a device with a reserved address belongs
 * there.
 */
public final class HomeNetwork {

  /** The header the reverse proxy adds: the addresses a request came through. */
  public static final String FORWARDED = "X-Forwarded-For";

  /** The addresses of other machines that count as this one: {@code cluster.web.trusted}. */
  private static volatile Set<InetAddress> trusted = Set.of();

  private HomeNetwork() {}

  /**
   * Names the other machines that count as this one, in place of any named before. {@link
   * WebGuards} calls this at start with {@code cluster.web.trusted}.
   *
   * @param addresses addresses as written in the settings; an empty one, or one that is not an
   *     address (a name is never looked up), is left out
   */
  public static void trust(final Collection<String> addresses) {
    trusted =
        addresses.stream()
            .map(String::strip)
            .map(HomeNetwork::parse)
            .filter(address -> address != null)
            .collect(Collectors.toUnmodifiableSet());
  }

  /**
   * Whether a request is the owner's: it came from this machine itself, not through the reverse
   * proxy and not from another machine on the home network.
   *
   * @param request the request
   * @return true if it carries no {@value #FORWARDED} and its sender's address is this machine's
   */
  public static boolean direct(final HttpServletRequest request) {
    return request.getHeader(FORWARDED) == null && local(request.getRemoteAddr());
  }

  /**
   * Whether a request came from outside the home network: through the reverse proxy. A request
   * without the proxy's header is from a machine at home, the owner's or another.
   *
   * @param request the request
   * @return true if it carries {@value #FORWARDED}
   */
  public static boolean proxied(final HttpServletRequest request) {
    return request.getHeader(FORWARDED) != null;
  }

  /**
   * Whether an address is this machine's own: loopback, or the address of one of its network
   * interfaces (a browser here that asks for the machine by its name comes from that one), or one
   * named as counting for it ({@link #trust}).
   *
   * @param address an address as the connection gives it, never a name
   * @return true if it is this machine's, or trusted as it
   */
  public static boolean local(final @Nullable String address) {
    return local(address, HomeNetwork::mine);
  }

  /**
   * {@link #local(String)} with the question "is this one of my interfaces' addresses" given.
   *
   * @param address an address as the connection gives it
   * @param mine whether an address belongs to one of this machine's interfaces
   * @return true if it is loopback, this machine's, or trusted
   */
  static boolean local(final @Nullable String address, final Predicate<InetAddress> mine) {
    final InetAddress parsed = address == null ? null : parse(address);
    if (parsed == null) return false;
    return parsed.isLoopbackAddress() || mine.test(parsed) || trusted.contains(parsed);
  }

  /** An address from its written form, or null if it is not one. A name is never looked up. */
  private static @Nullable InetAddress parse(final String address) {
    try {
      return InetAddress.ofLiteral(address);
    } catch (final IllegalArgumentException e) {
      return null;
    }
  }

  /** Whether one of this machine's network interfaces has an address. */
  static boolean mine(final InetAddress address) {
    try {
      return NetworkInterface.getByInetAddress(address) != null;
    } catch (final SocketException e) {
      return false;
    }
  }

  /**
   * The address a request came from: the last one in {@value #FORWARDED}, which is the one the
   * reverse proxy saw and added (anything before it is the client's own word); the connection's own
   * address for a direct request.
   *
   * @param request the request
   * @return the address, never empty for a request the proxy passed on
   */
  public static String address(final HttpServletRequest request) {
    final String forwarded = request.getHeader(FORWARDED);
    if (forwarded == null) return request.getRemoteAddr();
    final String last = forwarded.substring(forwarded.lastIndexOf(',') + 1).strip();
    return last.isEmpty() ? request.getRemoteAddr() : last;
  }
}
