package com.lantz.appcommons;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Downloads what a visitor's web link points at.
 *
 * <p>The pages are open to anyone, so a link is only followed to a public address: an {@code http}
 * or {@code https} link whose host resolves to nothing on this machine or the home network. Every
 * redirect is checked the same way, and a download stops at the largest size allowed.
 */
public class GuardedFetcher {

  /** How many redirects one link may go through. */
  public static final int MAX_HOPS = 3;

  private final HttpClient http =
      HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .followRedirects(HttpClient.Redirect.NEVER)
          .connectTimeout(Duration.ofSeconds(10))
          .build();
  private final Predicate<InetAddress> refused;
  private final long max;
  private final Duration timeout;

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
    this.refused = refused;
    this.max = max;
    this.timeout = timeout;
  }

  /** A link that can't be used; the message is a sentence for the page. */
  public static final class Refused extends IOException {
    private static final long serialVersionUID = 1L;

    /**
     * Creates the refusal.
     *
     * @param message a sentence for the page
     */
    public Refused(final String message) {
      super(message);
    }

    /**
     * Creates the refusal.
     *
     * @param message a sentence for the page
     * @param cause what went wrong
     */
    public Refused(final String message, final Throwable cause) {
      super(message, cause);
    }
  }

  /** Takes a download's body. */
  @FunctionalInterface
  private interface Taker {
    void take(InputStream body) throws IOException;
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
        body -> {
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
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    follow(link, body -> copy(body, out));
    return out.toByteArray();
  }

  private URI follow(final String link, final Taker taker) throws Refused {
    URI uri = parse(link);
    for (int hop = 0; hop <= MAX_HOPS; hop++) {
      check(uri);
      final HttpResponse<InputStream> res = get(uri);
      try (InputStream body = res.body()) {
        final String next = res.headers().firstValue("Location").orElse("");
        if (res.statusCode() / 100 == 3 && !next.isEmpty()) {
          uri = parse(uri.resolve(next).toString());
          continue;
        }
        if (res.statusCode() != 200) throw new Refused("That link didn’t answer with a file.");
        taker.take(body);
        return uri;
      } catch (Refused e) {
        throw e;
      } catch (IOException | IllegalArgumentException e) {
        throw new Refused("That link couldn’t be downloaded.", e);
      }
    }
    throw new Refused("That link redirects too many times.");
  }

  private static URI parse(final String link) throws Refused {
    try {
      final URI uri = new URI(link.strip());
      final String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
      if (uri.getHost() != null && ("http".equals(scheme) || "https".equals(scheme))) return uri;
    } catch (URISyntaxException e) {
      // said below
    }
    throw new Refused("That isn’t a web link. It should start with http:// or https://.");
  }

  /** Refuses a host that is, or may be, on this machine or the home network. */
  private void check(final URI uri) throws Refused {
    try {
      for (final InetAddress address : InetAddress.getAllByName(uri.getHost())) {
        if (refused.test(address)) throw new Refused("That link isn’t on the public internet.");
      }
    } catch (java.net.UnknownHostException e) {
      throw new Refused("That link’s site couldn’t be found.", e);
    }
  }

  private HttpResponse<InputStream> get(final URI uri) throws Refused {
    try {
      return http.send(
          HttpRequest.newBuilder(uri).timeout(timeout).GET().build(),
          HttpResponse.BodyHandlers.ofInputStream());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new Refused("That link couldn’t be downloaded.", e);
    } catch (IOException | IllegalArgumentException e) {
      throw new Refused("That link couldn’t be downloaded.", e);
    }
  }

  private void copy(final InputStream body, final OutputStream out) throws IOException {
    final byte[] buffer = new byte[64 * 1024];
    long total = 0;
    for (int n = body.read(buffer); n >= 0; n = body.read(buffer)) {
      total += n;
      if (total > max) throw new Refused("That file is too large.");
      out.write(buffer, 0, n);
    }
  }

  /**
   * Whether an address is on this machine or a private network.
   *
   * @param address the address a host resolved to
   * @return true if it is not on the public internet
   */
  public static boolean internal(final InetAddress address) {
    final byte[] b = address.getAddress();
    final boolean carrierNat = b.length == 4 && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64;
    final boolean uniqueLocal = b.length == 16 && (b[0] & 0xfe) == 0xfc;
    return address.isAnyLocalAddress()
        || address.isLoopbackAddress()
        || address.isLinkLocalAddress()
        || address.isSiteLocalAddress()
        || address.isMulticastAddress()
        || carrierNat
        || uniqueLocal;
  }
}
