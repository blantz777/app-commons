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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Predicate;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.util.Timeout;
import org.jspecify.annotations.Nullable;

/**
 * Downloads what a web link points at, for someone who isn't trusted to name an address on this
 * network: a visitor of a public page, or a model the router fetches for.
 *
 * <p>A link is only followed to a public address: an {@code http} or {@code https} link whose host
 * resolves to nothing on this machine or the home network. The check is made by the HTTP client's
 * own name lookup, so the addresses that were checked are the ones connected to; a name that
 * answers differently a moment later (DNS rebinding) has nothing to change (Ai-router#42). Every
 * redirect goes through the same lookup, and a download stops at the largest size allowed.
 */
public class GuardedFetcher {

  /** How many redirects one link may go through, unless {@link #withHops} says otherwise. */
  public static final int MAX_HOPS = 3;

  private static final Timeout CONNECT = Timeout.ofSeconds(10);

  /** Looks a host name up; the system's own lookup outside tests. */
  @FunctionalInterface
  public interface Lookup {
    /**
     * Every address of a host.
     *
     * @param host the name, or an address as text
     * @return its addresses
     * @throws UnknownHostException if there is none
     */
    InetAddress[] all(String host) throws UnknownHostException;
  }

  /**
   * What makes one fetcher differ from another.
   *
   * @param refused the addresses never connected to
   * @param open links fetched without that check
   * @param lookup the name lookup
   * @param max the largest download taken, in bytes
   * @param timeout how long one request may wait for an answer
   * @param hops how many redirects one link may go through
   * @param agent the User-Agent sent, or null for the HTTP client's own
   */
  private record Settings(
      Predicate<InetAddress> refused,
      Predicate<URI> open,
      Lookup lookup,
      long max,
      Duration timeout,
      int hops,
      @Nullable String agent) {}

  private final Settings settings;
  private final CloseableHttpClient guarded;
  private final CloseableHttpClient unguarded;

  /**
   * Creates the fetcher.
   *
   * @param max the largest download taken, in bytes
   * @param timeout how long one request may take
   */
  public GuardedFetcher(final long max, final Duration timeout) {
    this(GuardedFetcher::internal, max, timeout);
  }

  /**
   * Creates the fetcher with its own idea of which addresses to refuse, for tests.
   *
   * @param refused the addresses never connected to
   * @param max the largest download taken, in bytes
   * @param timeout how long one request may take
   */
  public GuardedFetcher(
      final Predicate<InetAddress> refused, final long max, final Duration timeout) {
    this(
        new Settings(
            refused, uri -> false, InetAddress::getAllByName, max, timeout, MAX_HOPS, null));
  }

  private GuardedFetcher(final Settings settings) {
    this.settings = settings;
    this.guarded = client(settings, new Guard(settings.lookup(), settings.refused()));
    this.unguarded = client(settings, new Guard(settings.lookup(), address -> false));
  }

  /**
   * The same fetcher with another limit on redirects.
   *
   * @param hops how many redirects one link may go through; 0 follows none
   * @return the new fetcher
   */
  public GuardedFetcher withHops(final int hops) {
    final Settings s = settings;
    return new GuardedFetcher(
        new Settings(s.refused(), s.open(), s.lookup(), s.max(), s.timeout(), hops, s.agent()));
  }

  /**
   * The same fetcher under another name.
   *
   * @param agent the User-Agent sent with every request
   * @return the new fetcher
   */
  public GuardedFetcher withAgent(final String agent) {
    final Settings s = settings;
    return new GuardedFetcher(
        new Settings(s.refused(), s.open(), s.lookup(), s.max(), s.timeout(), s.hops(), agent));
  }

  /**
   * The same fetcher with links it fetches wherever they lead: pages on this network that their
   * owner listed. Each redirect is asked about on its own, so an open link's redirect to another
   * address is checked like any link.
   *
   * @param open the links fetched without the address check
   * @return the new fetcher
   */
  public GuardedFetcher withOpen(final Predicate<URI> open) {
    final Settings s = settings;
    return new GuardedFetcher(
        new Settings(s.refused(), open, s.lookup(), s.max(), s.timeout(), s.hops(), s.agent()));
  }

  /**
   * The same fetcher with another name lookup, for tests.
   *
   * @param lookup the lookup
   * @return the new fetcher
   */
  GuardedFetcher withLookup(final Lookup lookup) {
    final Settings s = settings;
    return new GuardedFetcher(
        new Settings(s.refused(), s.open(), lookup, s.max(), s.timeout(), s.hops(), s.agent()));
  }

  // No redirects, retries, cookies or kept connections: each request is one lookup, one connection.
  // Not useSystemProperties(): through a proxy the lookup would be of the proxy's name.
  private static CloseableHttpClient client(final Settings settings, final DnsResolver resolver) {
    final Timeout wait = Timeout.of(settings.timeout());
    final HttpClientBuilder builder =
        HttpClients.custom()
            .setConnectionManager(
                PoolingHttpClientConnectionManagerBuilder.create()
                    .setDnsResolver(resolver)
                    .setMaxConnPerRoute(20)
                    .setMaxConnTotal(100)
                    .setDefaultConnectionConfig(
                        ConnectionConfig.custom()
                            .setConnectTimeout(CONNECT)
                            .setSocketTimeout(wait)
                            .build())
                    .build())
            .setDefaultRequestConfig(
                RequestConfig.custom()
                    .setConnectionRequestTimeout(CONNECT)
                    .setResponseTimeout(wait)
                    .build())
            .setConnectionReuseStrategy((request, response, context) -> false)
            .disableRedirectHandling()
            .disableAutomaticRetries()
            .disableCookieManagement()
            .disableAuthCaching();
    if (settings.agent() != null) builder.setUserAgent(settings.agent());
    return builder.build();
  }

  /**
   * The HTTP client's name lookup: every address of the host must be public, and the client
   * connects to what this returns, never to a second answer.
   */
  private record Guard(Lookup lookup, Predicate<InetAddress> refused) implements DnsResolver {
    @Override
    public InetAddress[] resolve(final String host) throws UnknownHostException {
      final InetAddress[] all = lookup.all(host);
      for (final InetAddress address : all) {
        if (refused.test(address)) throw new NotPublic(host);
      }
      return all;
    }

    @Override
    public String resolveCanonicalHostname(final String host) {
      return host;
    }
  }

  /** A host with an address that is refused; an UnknownHostException so the lookup may throw it. */
  private static final class NotPublic extends UnknownHostException {
    private static final long serialVersionUID = 1L;

    NotPublic(final String host) {
      super(host);
    }
  }

  /**
   * What a link gave.
   *
   * @param from the address it came from, after redirects
   * @param type its Content-Type, empty when the answer named none
   * @param body its bytes
   */
  @SuppressWarnings({"PMD.ArrayIsStoredDirectly", "ArrayRecordComponent"})
  public record Got(URI from, String type, byte[] body) {}

  /** Why a link was refused, for a caller that words it itself. */
  public enum Reason {
    /** Not an http(s) link with a host. */
    NOT_A_LINK,
    /** Its host has an address on this machine or a private network. */
    NOT_PUBLIC,
    /** Its host has no address. */
    UNKNOWN_HOST,
    /** It answered with an HTTP status that isn't a file's ({@link Refused#status}). */
    STATUS,
    /** It is larger than the fetcher takes. */
    TOO_LARGE,
    /** It redirects more often than the fetcher follows. */
    TOO_MANY_REDIRECTS,
    /** The download failed. */
    FAILED
  }

  /** A link that can't be used; the message is a sentence for the page. */
  public static final class Refused extends IOException {
    private static final long serialVersionUID = 1L;

    /** Why. */
    private final Reason reason;

    /** The HTTP status that wasn't a file's, or 0. */
    private final int status;

    /**
     * Creates the refusal of a download that failed.
     *
     * @param message a sentence for the page
     */
    public Refused(final String message) {
      this(Reason.FAILED, message, 0, null);
    }

    /**
     * Creates the refusal of a download that failed.
     *
     * @param message a sentence for the page
     * @param cause what went wrong
     */
    public Refused(final String message, final Throwable cause) {
      this(Reason.FAILED, message, 0, cause);
    }

    private Refused(
        final Reason reason,
        final String message,
        final int status,
        final @Nullable Throwable cause) {
      super(message, cause);
      this.reason = reason;
      this.status = status;
    }

    /**
     * Why the link was refused.
     *
     * @return the reason
     */
    public Reason reason() {
      return reason;
    }

    /**
     * The HTTP status the link answered with when that is why it was refused.
     *
     * @return the status, or 0 when the link was refused for another reason
     */
    public int status() {
      return status;
    }
  }

  /** Takes a download's body. */
  @FunctionalInterface
  private interface Taker {
    void take(String type, InputStream body) throws IOException;
  }

  /**
   * Downloads what a link points at into a file.
   *
   * @param link the link the visitor gave
   * @param into the file to write
   * @return the address the file came from, after redirects
   * @throws Refused if the link is not a public web address, doesn't answer with a file, or the
   *     file is too large
   */
  public URI fetch(final String link, final Path into) throws Refused {
    return follow(
        link,
        (type, body) -> {
          try (OutputStream out = Files.newOutputStream(into)) {
            copy(body, out);
          }
        });
  }

  /**
   * The bytes of what a link points at, held in memory only: nothing is written to disk.
   *
   * @param link the link the visitor gave
   * @return the file's bytes
   * @throws Refused if the link is not a public web address, doesn't answer with a file, or the
   *     file is too large
   */
  public byte[] bytes(final String link) throws Refused {
    return get(link).body();
  }

  /**
   * What a link points at, held in memory only, with where it came from and what it says it is.
   *
   * @param link the link
   * @return the answer
   * @throws Refused if the link is not a public web address, doesn't answer with a file, or the
   *     file is too large
   */
  public Got get(final String link) throws Refused {
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    final String[] said = {""};
    final URI from =
        follow(
            link,
            (type, body) -> {
              said[0] = type;
              copy(body, out);
            });
    return new Got(from, said[0], out.toByteArray());
  }

  private URI follow(final String link, final Taker taker) throws Refused {
    URI uri = parse(link);
    for (int hop = 0; hop <= settings.hops(); hop++) {
      final String next = request(uri, taker);
      if (next == null) return uri;
      try {
        uri = parse(uri.resolve(next).toString());
      } catch (IllegalArgumentException e) {
        throw new Refused("That link couldn’t be downloaded.", e);
      }
    }
    throw new Refused(Reason.TOO_MANY_REDIRECTS, "That link redirects too many times.", 0, null);
  }

  /** One request; the address a redirect names, or null when the body was taken. */
  private @Nullable String request(final URI uri, final Taker taker) throws Refused {
    final CloseableHttpClient client = settings.open().test(uri) ? unguarded : guarded;
    try {
      return client.execute(new HttpGet(uri), response -> answer(response, taker));
    } catch (Refused e) {
      throw e;
    } catch (NotPublic e) {
      throw new Refused(Reason.NOT_PUBLIC, "That link isn’t on the public internet.", 0, e);
    } catch (UnknownHostException e) {
      throw new Refused(Reason.UNKNOWN_HOST, "That link’s site couldn’t be found.", 0, e);
    } catch (IOException | RuntimeException e) {
      throw new Refused("That link couldn’t be downloaded.", e);
    }
  }

  private static @Nullable String answer(final ClassicHttpResponse response, final Taker taker)
      throws IOException {
    final int status = response.getCode();
    final Header location = response.getFirstHeader("Location");
    if (status / 100 == 3 && location != null && !location.getValue().isEmpty()) {
      return location.getValue();
    }
    if (status != 200)
      throw new Refused(Reason.STATUS, "That link didn’t answer with a file.", status, null);
    final HttpEntity entity = response.getEntity(); // never null for a 200
    final String type = entity.getContentType();
    try (InputStream body = entity.getContent()) {
      taker.take(type == null ? "" : type, body);
    }
    return null;
  }

  private static URI parse(final String link) throws Refused {
    try {
      final URI uri = new URI(link.strip());
      final String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
      if (uri.getHost() != null && ("http".equals(scheme) || "https".equals(scheme))) return uri;
    } catch (URISyntaxException e) {
      // said below
    }
    throw new Refused(
        Reason.NOT_A_LINK,
        "That isn’t a web link. It should start with http:// or https://.",
        0,
        null);
  }

  private void copy(final InputStream body, final OutputStream out) throws IOException {
    final byte[] buffer = new byte[64 * 1024];
    long total = 0;
    for (int n = body.read(buffer); n >= 0; n = body.read(buffer)) {
      total += n;
      if (total > settings.max())
        throw new Refused(Reason.TOO_LARGE, "That file is too large.", 0, null);
      out.write(buffer, 0, n);
    }
  }

  /**
   * Whether an address is on this machine or a private network, or may lead to one: besides the
   * private, loopback, link-local and multicast ranges, carrier NAT (100.64/10, which VPNs such as
   * Tailscale use too), the reserved IPv4 ranges, and the IPv6 ranges that carry an IPv4 address
   * inside them (NAT64's 64:ff9b::/32, 6to4, Teredo, IPv4-compatible), since where those lead
   * depends on the address inside and on a gateway (Ai-router#42).
   *
   * @param address the address a host resolved to
   * @return true if it is not on the public internet
   */
  public static boolean internal(final InetAddress address) {
    final byte[] b = address.getAddress();
    return address.isAnyLocalAddress()
        || address.isLoopbackAddress()
        || address.isLinkLocalAddress()
        || address.isSiteLocalAddress()
        || address.isMulticastAddress()
        || (b.length == 4 ? reserved4(b[0] & 0xff, b[1] & 0xff, b[2] & 0xff) : reserved6(b));
  }

  private static boolean reserved4(final int first, final int second, final int third) {
    final boolean thisNetwork = first == 0;
    final boolean carrierNat = first == 100 && (second & 0xc0) == 64;
    final boolean protocols = first == 192 && second == 0 && third == 0;
    final boolean benchmarks = first == 198 && (second & 0xfe) == 18;
    return thisNetwork || carrierNat || protocols || benchmarks || first >= 240;
  }

  private static boolean reserved6(final byte[] b) {
    final int prefix =
        (b[0] & 0xff) << 24 | (b[1] & 0xff) << 16 | (b[2] & 0xff) << 8 | (b[3] & 0xff);
    final boolean uniqueLocal = (b[0] & 0xfe) == 0xfc;
    final boolean nat64 = prefix == 0x0064_ff9b;
    final boolean sixToFour = prefix >>> 16 == 0x2002;
    final boolean teredo = prefix == 0x2001_0000;
    final boolean ipv4Inside = Arrays.equals(b, 0, 12, new byte[12], 0, 12);
    return uniqueLocal || nat64 || sixToFour || teredo || ipv4Inside;
  }
}
