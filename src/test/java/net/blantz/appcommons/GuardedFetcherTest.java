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

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static net.blantz.appcommons.testing.TestNet.LOOPBACK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GuardedFetcherTest {

  private static final Duration WAIT = Duration.ofSeconds(30);

  @TempDir Path tmp;
  private WireMockServer web;
  private Path into;

  /** Lets the stub server's loopback address through, and nothing else that is internal. */
  private final GuardedFetcher fetcher = new GuardedFetcher(a -> !a.isLoopbackAddress(), 4, WAIT);

  @BeforeEach
  void start() {
    web = new WireMockServer(WireMockConfiguration.options().dynamicPort().bindAddress(LOOPBACK));
    web.start();
    into = tmp.resolve("audio.bin");
  }

  @AfterEach
  void stop() {
    web.stop();
  }

  private String at(final String path) {
    return "http://" + LOOPBACK + ":" + web.port() + path;
  }

  @Test
  void theNameLookupHandsBackTheHostAsItsCanonicalName() throws Exception {
    final Class<?> guard = Class.forName("net.blantz.appcommons.GuardedFetcher$Guard");
    final java.lang.reflect.Constructor<?> constructor = guard.getDeclaredConstructors()[0];
    constructor.setAccessible(true);
    final org.apache.hc.client5.http.DnsResolver resolver =
        (org.apache.hc.client5.http.DnsResolver)
            constructor.newInstance(
                (GuardedFetcher.Lookup) host -> new InetAddress[0],
                (java.util.function.Predicate<InetAddress>) a -> false);
    assertThat(resolver.resolveCanonicalHostname("example.com")).isEqualTo("example.com");
  }

  @Test
  void aFileIsDownloadedThroughRedirects() throws Exception {
    web.stubFor(get("/a").willReturn(aResponse().withStatus(302).withHeader("Location", "/b")));
    web.stubFor(
        get("/b")
            .willReturn(aResponse().withStatus(301).withHeader("Location", at("/c/song.mp3"))));
    web.stubFor(get("/c/song.mp3").willReturn(aResponse().withBody(new byte[] {1, 2, 3, 4})));
    final URI from = fetcher.fetch("  " + at("/a") + " ", into);
    assertThat(from).isEqualTo(URI.create(at("/c/song.mp3")));
    assertThat(Files.readAllBytes(into)).containsExactly(1, 2, 3, 4);
  }

  @Test
  void tooManyRedirectsAndARedirectToNowhereAreRefused() {
    for (int i = 0; i <= GuardedFetcher.MAX_HOPS; i++) {
      web.stubFor(
          get("/r" + i)
              .willReturn(aResponse().withStatus(302).withHeader("Location", "/r" + (i + 1))));
    }
    web.stubFor(get("/r" + (GuardedFetcher.MAX_HOPS + 1)).willReturn(aResponse().withBody("x")));
    assertThatThrownBy(() -> fetcher.fetch(at("/r0"), into))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("too many times");
    assertThat(web.findAll(getRequestedFor(urlEqualTo("/r" + (GuardedFetcher.MAX_HOPS + 1)))))
        .isEmpty();
    // One hop fewer is fine.
    assertThat(catchRefused("/r1")).isNull();

    web.stubFor(
        get("/ftp")
            .willReturn(aResponse().withStatus(302).withHeader("Location", "ftp://example.com/x")));
    assertThat(catchRefused("/ftp")).contains("isn’t a web link");
    // A 3xx without a Location is not a file.
    web.stubFor(get("/304").willReturn(aResponse().withStatus(304)));
    assertThat(catchRefused("/304")).contains("didn’t answer with a file");
  }

  private String catchRefused(final String path) {
    try {
      fetcher.fetch(at(path), into);
      return null;
    } catch (GuardedFetcher.Refused e) {
      return e.getMessage();
    }
  }

  @Test
  void whatIsNotAFileOrIsTooLargeIsRefused() {
    web.stubFor(get("/missing").willReturn(aResponse().withStatus(404)));
    web.stubFor(get("/created").willReturn(aResponse().withStatus(201).withBody("x")));
    web.stubFor(get("/big").willReturn(aResponse().withBody(new byte[] {1, 2, 3, 4, 5})));
    web.stubFor(get("/broken").willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
    assertThat(catchRefused("/missing")).contains("didn’t answer with a file");
    assertThat(catchRefused("/created")).contains("didn’t answer with a file");
    assertThat(catchRefused("/big")).contains("too large");
    assertThat(catchRefused("/broken")).contains("couldn’t be downloaded");
    // The folder to write into is gone.
    web.stubFor(get("/ok").willReturn(aResponse().withBody("x")));
    assertThatThrownBy(() -> fetcher.fetch(at("/ok"), tmp.resolve("none/audio.bin")))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("couldn’t be downloaded");
  }

  @Test
  void onlyPublicWebLinksAreFollowed() {
    final GuardedFetcher real = new GuardedFetcher(4, WAIT);
    for (final String link :
        new String[] {
          "",
          "song.mp3",
          "ftp://example.com/a.mp3",
          "file:///etc/passwd",
          "http:///a",
          "http://exa mple.com/"
        }) {
      assertThatThrownBy(() -> real.fetch(link, into))
          .isInstanceOf(GuardedFetcher.Refused.class)
          .hasMessageContaining("isn’t a web link");
    }
    for (final String link :
        new String[] {
          at("/x"), "http://localhost:8080/v1/models", "HTTPS://10.0.0.247/", "http://[::1]/"
        }) {
      assertThatThrownBy(() -> real.fetch(link, into))
          .isInstanceOf(GuardedFetcher.Refused.class)
          .hasMessageContaining("public internet");
    }
    assertThatThrownBy(() -> real.fetch("http://no-such-host.invalid/a.mp3", into))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("couldn’t be found");
    assertThat(web.getAllServeEvents()).isEmpty();
    assertThat(into).doesNotExist();
  }

  @Test
  void aRedirectToAnInternalAddressIsRefused() {
    // Only the stub's own address is let through: a redirect to another loopback name is not.
    final GuardedFetcher strict =
        new GuardedFetcher(a -> !a.getHostAddress().equals(LOOPBACK), 4, WAIT);
    web.stubFor(
        get("/in")
            .willReturn(
                aResponse().withStatus(302).withHeader("Location", "http://10.0.0.254:6333/")));
    assertThatThrownBy(() -> strict.fetch(at("/in"), into))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("public internet");
  }

  /** A lookup that answers a made-up name with each of the given addresses in turn. */
  private static GuardedFetcher.Lookup answering(
      final AtomicInteger asked, final String... answers) {
    return host -> {
      final String[] now =
          answers[Math.min(asked.getAndIncrement(), answers.length - 1)].split(",", -1);
      final InetAddress[] all = new InetAddress[now.length];
      for (int i = 0; i < now.length; i++) all[i] = InetAddress.getByName(now[i]);
      return all;
    };
  }

  private String named(final String host, final String path) {
    return "http://" + host + ":" + web.port() + path;
  }

  @Test
  void theAddressThatWasCheckedIsTheOneConnectedTo() throws Exception {
    // Ai-router#42, DNS rebinding: the name's first answer is the stub, every later one is the NAS.
    // One lookup is made, by the client itself, so there is no second answer to connect to.
    final AtomicInteger asked = new AtomicInteger();
    final GuardedFetcher rebound = fetcher.withLookup(answering(asked, LOOPBACK, "10.0.0.254"));
    web.stubFor(get("/a").willReturn(aResponse().withBody("ok")));
    final GuardedFetcher.Got got = rebound.get(named("rebind.example", "/a"));
    assertThat(got.body()).isEqualTo("ok".getBytes(StandardCharsets.UTF_8));
    assertThat(asked).hasValue(1);
    web.verify(
        getRequestedFor(urlEqualTo("/a"))
            .withHeader("Host", equalTo("rebind.example:" + web.port())));
    // The next request looks the name up again, gets the NAS, and is refused before connecting.
    assertThatThrownBy(() -> rebound.get(named("rebind.example", "/a")))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("public internet");
    assertThat(web.findAll(getRequestedFor(urlEqualTo("/a")))).hasSize(1);
  }

  @Test
  void aRedirectIsLookedUpOnItsOwnAndEveryAddressMustBePublic() {
    final AtomicInteger asked = new AtomicInteger();
    final GuardedFetcher rebound = fetcher.withLookup(answering(asked, LOOPBACK, "10.0.0.254"));
    web.stubFor(
        get("/a")
            .willReturn(
                aResponse().withStatus(302).withHeader("Location", named("rebind.example", "/b"))));
    web.stubFor(get("/b").willReturn(aResponse().withBody("no")));
    assertThatThrownBy(() -> rebound.get(named("rebind.example", "/a")))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("public internet");
    assertThat(asked).hasValue(2);
    assertThat(web.findAll(getRequestedFor(urlEqualTo("/b")))).isEmpty();
    // A name with one address on this network among public ones is refused whole.
    final GuardedFetcher mixed =
        fetcher.withLookup(answering(new AtomicInteger(), LOOPBACK + ",10.0.0.254"));
    assertThatThrownBy(() -> mixed.get(named("mixed.example", "/b")))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("public internet");
    assertThat(web.findAll(getRequestedFor(urlEqualTo("/b")))).isEmpty();
  }

  @Test
  void openLinksAreFetchedWhereverTheyLeadButTheirRedirectsAreChecked() throws Exception {
    final GuardedFetcher real = new GuardedFetcher(4, WAIT);
    final GuardedFetcher open = real.withOpen(uri -> uri.toString().startsWith(at("/open/")));
    web.stubFor(get("/open/a").willReturn(aResponse().withBody("lan")));
    web.stubFor(
        get("/open/out")
            .willReturn(aResponse().withStatus(302).withHeader("Location", at("/closed"))));
    web.stubFor(get("/closed").willReturn(aResponse().withBody("no")));
    assertThat(open.bytes(at("/open/a"))).isEqualTo("lan".getBytes(StandardCharsets.UTF_8));
    assertThatThrownBy(() -> open.bytes(at("/open/out")))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("public internet");
    assertThatThrownBy(() -> real.bytes(at("/open/a")))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("public internet");
    assertThat(web.findAll(getRequestedFor(urlEqualTo("/closed")))).isEmpty();
    assertThat(web.findAll(getRequestedFor(urlEqualTo("/open/a")))).hasSize(1);
  }

  @Test
  void theAnswerSaysWhereItCameFromAndWhatItIs() throws Exception {
    web.stubFor(get("/a").willReturn(aResponse().withStatus(302).withHeader("Location", "/b")));
    web.stubFor(
        get("/b")
            .willReturn(
                aResponse().withHeader("Content-Type", "text/html; charset=utf-8").withBody("hi")));
    web.stubFor(get("/bare").willReturn(aResponse().withBody("x")));
    final GuardedFetcher.Got got = fetcher.withAgent("test-agent/1").get(at("/a"));
    assertThat(got.from()).isEqualTo(URI.create(at("/b")));
    assertThat(got.type()).isEqualTo("text/html; charset=utf-8");
    assertThat(got.body()).isEqualTo("hi".getBytes(StandardCharsets.UTF_8));
    web.verify(getRequestedFor(urlEqualTo("/b")).withHeader("User-Agent", equalTo("test-agent/1")));
    assertThat(fetcher.get(at("/bare")).type()).isEmpty();
    web.verify(getRequestedFor(urlEqualTo("/bare")).withHeader("User-Agent", containing("Apache")));
  }

  @Test
  void theLimitOnRedirectsCanBeSetAndARefusalCarriesItsStatus() throws Exception {
    web.stubFor(get("/a").willReturn(aResponse().withStatus(302).withHeader("Location", "/b")));
    web.stubFor(get("/b").willReturn(aResponse().withBody("x")));
    web.stubFor(get("/missing").willReturn(aResponse().withStatus(404)));
    web.stubFor(
        get("/odd")
            .willReturn(
                aResponse().withStatus(302).withHeader("Location", "http://exa mple.com/")));
    assertThatThrownBy(() -> fetcher.withHops(0).get(at("/a")))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("too many times");
    assertThat(fetcher.withHops(1).get(at("/a")).body()).hasSize(1);
    for (int i = 0; i < 6; i++) {
      web.stubFor(
          get("/h" + i)
              .willReturn(aResponse().withStatus(302).withHeader("Location", "/h" + (i + 1))));
    }
    web.stubFor(get("/h6").willReturn(aResponse().withBody("x")));
    assertThat(fetcher.withHops(6).get(at("/h0")).from()).isEqualTo(URI.create(at("/h6")));
    assertThatThrownBy(() -> fetcher.get(at("/missing")))
        .isInstanceOfSatisfying(
            GuardedFetcher.Refused.class, e -> assertThat(e.status()).isEqualTo(404));
    assertThatThrownBy(() -> fetcher.get(at("/odd")))
        .isInstanceOfSatisfying(
            GuardedFetcher.Refused.class,
            e -> {
              assertThat(e).hasMessageContaining("couldn’t be downloaded");
              assertThat(e.status()).isZero();
            });
    assertThat(new GuardedFetcher.Refused("x").status()).isZero();
    assertThat(why("/missing")).isEqualTo(GuardedFetcher.Reason.STATUS);
    assertThat(why("/odd")).isEqualTo(GuardedFetcher.Reason.FAILED);
    assertThat(why("/h0")).isEqualTo(GuardedFetcher.Reason.TOO_MANY_REDIRECTS);
    web.stubFor(get("/big").willReturn(aResponse().withBody(new byte[5])));
    assertThat(why("/big")).isEqualTo(GuardedFetcher.Reason.TOO_LARGE);
    assertThat(reason(fetcher, "ftp://example.com/")).isEqualTo(GuardedFetcher.Reason.NOT_A_LINK);
    assertThat(reason(fetcher, "http://10.0.0.254/")).isEqualTo(GuardedFetcher.Reason.NOT_PUBLIC);
    assertThat(reason(fetcher, "http://no-such-host.invalid/"))
        .isEqualTo(GuardedFetcher.Reason.UNKNOWN_HOST);
    assertThat(new GuardedFetcher.Refused("x").reason()).isEqualTo(GuardedFetcher.Reason.FAILED);
    assertThat(new GuardedFetcher.Refused("x", new IOException("y")).reason())
        .isEqualTo(GuardedFetcher.Reason.FAILED);
    // Only a 3xx is a redirect, and only with somewhere to go.
    web.stubFor(get("/200").willReturn(aResponse().withHeader("Location", "/b").withBody("yz")));
    web.stubFor(get("/302").willReturn(aResponse().withStatus(302).withHeader("Location", "")));
    assertThat(fetcher.get(at("/200")).body()).hasSize(2);
    assertThatThrownBy(() -> fetcher.get(at("/302")))
        .isInstanceOfSatisfying(
            GuardedFetcher.Refused.class, e -> assertThat(e.status()).isEqualTo(302));
  }

  private GuardedFetcher.Reason why(final String path) {
    return reason(fetcher, at(path));
  }

  private static GuardedFetcher.Reason reason(final GuardedFetcher from, final String link) {
    try {
      from.get(link);
      return null;
    } catch (GuardedFetcher.Refused e) {
      return e.reason();
    }
  }

  @Test
  void internalAddressesAreKnown() throws Exception {
    for (final String internal :
        new String[] {
          "0.0.0.0",
          "127.0.0.1",
          "10.0.0.247",
          "172.16.0.1",
          "192.168.1.1",
          "169.254.169.254",
          "100.64.0.1",
          "100.127.255.255",
          "224.0.0.1",
          "::1",
          "::",
          "fe80::1",
          "fc00::1",
          "fd12::1",
          "ff02::1",
          // Ai-router#42: reserved IPv4, and IPv6 that carries an IPv4 address inside.
          "0.1.2.3",
          "192.0.0.8",
          "198.18.0.1",
          "198.19.255.255",
          "240.0.0.1",
          "255.255.255.255",
          "64:ff9b::a00:f7",
          "64:ff9b:1::a00:f7",
          "2002:a00:f7::1",
          "2001:0:4136:e378::1",
          "::10.0.0.247"
        }) {
      assertThat(GuardedFetcher.internal(InetAddress.getByName(internal))).as(internal).isTrue();
    }
    for (final String open :
        new String[] {
          "93.184.216.34",
          "100.63.255.255",
          "100.128.0.1",
          "101.64.0.1",
          "8.8.8.8",
          "2606:4700::1111",
          "fe00::1",
          "1.0.0.1",
          "192.0.1.1",
          "192.1.0.1",
          "193.0.0.1",
          "198.17.255.255",
          "198.20.0.1",
          "197.18.0.1",
          "239.255.255.255".replace("239", "223"),
          "64:ff9a::1",
          "65:ff9b::1",
          "2001:1::1",
          "2001:db8::1".replace("db8", "4860"),
          "2003::1",
          "2102::1",
          "0:0:0:0:0:1::1",
          "0:1::1",
          "f000::1"
        }) {
      assertThat(GuardedFetcher.internal(InetAddress.getByName(open))).as(open).isFalse();
    }
  }

  @Test
  void anInterruptedDownloadIsRefused() {
    web.stubFor(get("/slow").willReturn(aResponse().withFixedDelay(5000).withBody("x")));
    Thread.currentThread().interrupt();
    try {
      assertThat(catchRefused("/slow")).contains("couldn’t be downloaded");
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void aFileComesAsBytesUpToTheLargestAllowed() throws Exception {
    web.stubFor(get("/p.jpg").willReturn(aResponse().withBody(new byte[] {9, 8, 7})));
    assertThat(fetcher.bytes(at("/p.jpg"))).containsExactly(9, 8, 7);
    // Exactly the largest allowed is taken, to memory and to a file.
    web.stubFor(get("/four.jpg").willReturn(aResponse().withBody(new byte[] {1, 2, 3, 4})));
    assertThat(fetcher.bytes(at("/four.jpg"))).hasSize(4);
    fetcher.fetch(at("/four.jpg"), into);
    assertThat(into).hasSize(4);
    web.stubFor(get("/big.jpg").willReturn(aResponse().withBody(new byte[] {1, 2, 3, 4, 5})));
    assertThatThrownBy(() -> fetcher.bytes(at("/big.jpg")))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("too large");
    assertThatThrownBy(() -> new GuardedFetcher(4, WAIT).bytes("http://localhost/x"))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("public internet");
  }

  @Test
  void aSiteSlowerThanTheTimeoutIsRefused() {
    web.stubFor(get("/slow").willReturn(aResponse().withFixedDelay(3000).withBody("x")));
    final GuardedFetcher hasty =
        new GuardedFetcher(a -> !a.isLoopbackAddress(), 4, Duration.ofMillis(200));
    assertThatThrownBy(() -> hasty.bytes(at("/slow")))
        .isInstanceOf(GuardedFetcher.Refused.class)
        .hasMessageContaining("couldn’t be downloaded");
  }
}
