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

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;

/**
 * Answers only requests that ask for the app by one of its own names (the {@code Host} header).
 *
 * <p>A web page anywhere can point a name of its own at an address on the home network and have a
 * visitor's browser talk to the app as if it were that page's own site (DNS rebinding,
 * cluster-build#44). Such a request still names the page's host, so it is refused here, before
 * anything else sees it.
 *
 * <p>A page on another site can also just send a request here from the visitor's browser, which
 * then says where the page came from ({@code Origin}). The apps' pages are their own, so a request
 * with an {@code Origin} that is not one of the app's names is refused the same way.
 *
 * <p>With no names given, everything is answered: a test, or an app run by hand without the
 * cluster's settings.
 */
public final class HostCheck implements Filter, Ordered {

  /** What a request for another host gets: 421, "not the site you asked for". */
  public static final int REFUSED = 421;

  private final Set<String> names;

  /**
   * Makes the check.
   *
   * @param names the host names and addresses the app answers to, without ports; case and blanks
   *     around them don't matter
   */
  public HostCheck(final Collection<String> names) {
    this.names =
        names.stream()
            .map(n -> n.strip().toLowerCase(Locale.ROOT))
            .filter(n -> !n.isEmpty())
            .collect(Collectors.toUnmodifiableSet());
  }

  /**
   * The host a {@code Host} header names, without its port: {@code example.net} for {@code
   * Example.net:8080}, {@code [::1]} for {@code [::1]:8080}.
   *
   * @param host the header's value, or null when there is none
   * @return the name in lower case, empty for no header
   */
  public static String name(final @Nullable String host) {
    if (host == null) return "";
    final String h = host.strip().toLowerCase(Locale.ROOT);
    // An IPv6 address is in brackets and has colons of its own; its port follows the bracket.
    final int end = h.startsWith("[") ? h.indexOf(']') + 1 : h.indexOf(':');
    return end > 0 ? h.substring(0, end) : h;
  }

  /**
   * Whether a {@code Host} header names this app.
   *
   * @param host the header's value, or null
   * @return true if it is one of the app's names, or no names were given
   */
  public boolean allows(final @Nullable String host) {
    return names.isEmpty() || names.contains(name(host));
  }

  /**
   * Whether an {@code Origin} header is one of the app's own pages.
   *
   * @param origin the header's value ({@code https://example.net:8443}, or {@code null} as a word
   *     for a page with no site), or null when the request has none
   * @return true if there is none, or its host is one of the app's names, or no names were given
   */
  public boolean allowsOrigin(final @Nullable String origin) {
    if (origin == null || names.isEmpty()) return true;
    final int at = origin.indexOf("://");
    return at > 0 && names.contains(name(origin.substring(at + 3)));
  }

  @Override
  public void doFilter(
      final ServletRequest request, final ServletResponse response, final FilterChain chain)
      throws IOException, ServletException {
    final HttpServletRequest asked = (HttpServletRequest) request;
    // The server name is the Host header's name (the request line's, for the rare absolute one).
    if (allows(asked.getServerName()) && allowsOrigin(asked.getHeader("Origin"))) {
      chain.doFilter(request, response);
      return;
    }
    final HttpServletResponse refused = (HttpServletResponse) response;
    refused.setStatus(REFUSED);
    refused.setContentType("text/plain;charset=UTF-8");
    refused.getWriter().write("This app does not answer to that host name.");
  }

  /** Before every other filter: a refused request reaches nothing. */
  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE;
  }
}
