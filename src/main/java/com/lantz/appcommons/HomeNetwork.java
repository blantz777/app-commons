package com.lantz.appcommons;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Where a request came from. The apps are public only through the reverse proxy, which adds {@value
 * #FORWARDED} to every request it passes on.
 *
 * <p>The owner is whoever asks from the machine the app runs on: a browser there, or a tunnel to
 * it. A request without the proxy's header is not enough (cluster-build#44): every device on the
 * home network can send one, and so can a web page open in a browser at home. Such a request is an
 * ordinary visitor's.
 */
public final class HomeNetwork {

  /** The header the reverse proxy adds: the addresses a request came through. */
  public static final String FORWARDED = "X-Forwarded-For";

  private HomeNetwork() {}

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
   * interfaces (a browser here that asks for the machine by its name comes from that one).
   *
   * @param address an address as the connection gives it, never a name
   * @return true if it is this machine's
   */
  public static boolean local(final @Nullable String address) {
    return local(address, HomeNetwork::mine);
  }

  /**
   * {@link #local(String)} with the question "is this one of my interfaces' addresses" given.
   *
   * @param address an address as the connection gives it
   * @param mine whether an address belongs to one of this machine's interfaces
   * @return true if it is loopback or this machine's
   */
  static boolean local(final @Nullable String address, final Predicate<InetAddress> mine) {
    if (address == null) return false;
    final InetAddress parsed;
    try {
      // A literal only: a name is never looked up.
      parsed = InetAddress.ofLiteral(address);
    } catch (final IllegalArgumentException e) {
      return false;
    }
    return parsed.isLoopbackAddress() || mine.test(parsed);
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
