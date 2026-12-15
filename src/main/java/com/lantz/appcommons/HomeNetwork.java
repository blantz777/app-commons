package com.lantz.appcommons;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Where a request came from. The apps are public only through the reverse proxy, which adds {@value
 * #FORWARDED} to every request it passes on; a request without it reached the app directly, which
 * only the home network can do.
 *
 * <p>This holds only while the proxy sets the header itself and the app's port is closed to the
 * outside.
 */
public final class HomeNetwork {

  /** The header the reverse proxy adds: the addresses a request came through. */
  public static final String FORWARDED = "X-Forwarded-For";

  private HomeNetwork() {}

  /**
   * Whether a request came straight from the home network, not through the reverse proxy.
   *
   * @param request the request
   * @return true if it carries no {@value #FORWARDED}
   */
  public static boolean direct(final HttpServletRequest request) {
    return request.getHeader(FORWARDED) == null;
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
