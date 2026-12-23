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

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import net.blantz.appcommons.testing.DirectExecutorService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** Words, HomeNetwork, AddressLimiter, Uploads and the test fixtures. */
class SmallThingsTest {

  @Test
  void textBecomesOneTrimmedLineCutToLength() {
    assertThat(Words.clean(null, 10)).isEmpty();
    assertThat(Words.clean("  a \t\n b\u0000\u0001c  ", 10)).isEqualTo("a b c");
    assertThat(Words.clean("abcdef", 3)).isEqualTo("abc");
    assertThat(Words.clean("abc", 3)).isEqualTo("abc");
    // A cut that ends on a space is trimmed again.
    assertThat(Words.clean("ab cd", 3)).isEqualTo("ab");
    assertThat(Words.clean("", 3)).isEmpty();
  }

  @Test
  void onlyARequestFromThisMachineItselfIsTheOwners() {
    final MockHttpServletRequest here = new MockHttpServletRequest();
    here.setRemoteAddr("127.0.0.1");
    assertThat(HomeNetwork.direct(here)).isTrue();
    assertThat(HomeNetwork.address(here)).isEqualTo("127.0.0.1");

    // Another machine on the home network sends no proxy header either: an ordinary visitor.
    final MockHttpServletRequest neighbour = new MockHttpServletRequest();
    neighbour.setRemoteAddr("192.0.2.5");
    assertThat(HomeNetwork.direct(neighbour)).isFalse();
    assertThat(HomeNetwork.address(neighbour)).isEqualTo("192.0.2.5");

    final MockHttpServletRequest proxied = new MockHttpServletRequest();
    proxied.setRemoteAddr("10.0.0.2");
    proxied.addHeader(HomeNetwork.FORWARDED, "203.0.113.9");
    assertThat(HomeNetwork.direct(proxied)).isFalse();
    assertThat(HomeNetwork.address(proxied)).isEqualTo("203.0.113.9");

    // The proxy's header from this machine itself is still not the owner.
    final MockHttpServletRequest tunnelled = new MockHttpServletRequest();
    tunnelled.setRemoteAddr("127.0.0.1");
    tunnelled.addHeader(HomeNetwork.FORWARDED, "203.0.113.9");
    assertThat(HomeNetwork.direct(tunnelled)).isFalse();
  }

  @Test
  void thisMachinesAddressesAreLoopbackAndItsInterfaces() throws Exception {
    assertThat(HomeNetwork.local("127.0.0.1")).isTrue();
    assertThat(HomeNetwork.local("::1")).isTrue();
    assertThat(HomeNetwork.local("0:0:0:0:0:0:0:1")).isTrue();
    assertThat(HomeNetwork.local("192.0.2.5")).isFalse();
    assertThat(HomeNetwork.local(null)).isFalse();
    // A name is never looked up, and nonsense is nobody's address.
    assertThat(HomeNetwork.local("localhost")).isFalse();
    assertThat(HomeNetwork.local("")).isFalse();
    assertThat(HomeNetwork.local("not an address")).isFalse();

    // An address of one of the machine's interfaces is its own; the question is asked of the
    // address itself.
    final java.net.InetAddress lan = java.net.InetAddress.ofLiteral("192.0.2.7");
    assertThat(HomeNetwork.local("192.0.2.7", lan::equals)).isTrue();
    assertThat(HomeNetwork.local("192.0.2.8", lan::equals)).isFalse();
    assertThat(HomeNetwork.local("127.0.0.1", a -> false)).isTrue();

    assertThat(HomeNetwork.mine(java.net.InetAddress.getLoopbackAddress())).isTrue();
    assertThat(HomeNetwork.mine(lan)).isFalse();
  }

  @Test
  void aMachineNamedAsTrustedCountsAsThisOne() {
    final MockHttpServletRequest tablet = new MockHttpServletRequest();
    tablet.setRemoteAddr("192.0.2.76");
    assertThat(HomeNetwork.direct(tablet)).isFalse();
    try {
      // Spaces around an address, an empty entry, a name and nonsense in the list do no harm.
      HomeNetwork.trust(java.util.List.of(" 192.0.2.76 ", "", "tablet.example", "2001:db8::76"));
      assertThat(HomeNetwork.local("192.0.2.76")).isTrue();
      assertThat(HomeNetwork.direct(tablet)).isTrue();
      // The address is compared, not its spelling.
      assertThat(HomeNetwork.local("2001:db8:0:0:0:0:0:76")).isTrue();
      assertThat(HomeNetwork.local("192.0.2.77")).isFalse();
      assertThat(HomeNetwork.local("tablet.example")).isFalse();
      assertThat(HomeNetwork.local("192.0.2.76", a -> false)).isTrue();
      // Through the reverse proxy it is a visitor like any other.
      tablet.addHeader(HomeNetwork.FORWARDED, "192.0.2.76");
      assertThat(HomeNetwork.direct(tablet)).isFalse();

      // A new list replaces the one before.
      HomeNetwork.trust(java.util.List.of("192.0.2.77"));
      assertThat(HomeNetwork.local("192.0.2.76")).isFalse();
      assertThat(HomeNetwork.local("192.0.2.77")).isTrue();
    } finally {
      HomeNetwork.trust(java.util.List.of());
    }
    assertThat(HomeNetwork.local("192.0.2.77")).isFalse();
  }

  @Test
  void theAddressIsTheOneTheProxyAddedNotTheClientsWord() {
    final MockHttpServletRequest forged = new MockHttpServletRequest();
    forged.setRemoteAddr("10.0.0.2");
    forged.addHeader(HomeNetwork.FORWARDED, "1.2.3.4, 198.51.100.7 ");
    assertThat(HomeNetwork.address(forged)).isEqualTo("198.51.100.7");

    final MockHttpServletRequest empty = new MockHttpServletRequest();
    empty.setRemoteAddr("10.0.0.2");
    empty.addHeader(HomeNetwork.FORWARDED, "1.2.3.4, ");
    assertThat(HomeNetwork.address(empty)).isEqualTo("10.0.0.2");
    assertThat(HomeNetwork.direct(empty)).isFalse();
  }

  @Test
  void anAddressMayOnlySoOftenInAStretch() {
    final AtomicLong now = new AtomicLong(1_000);
    final AddressLimiter limiter = new AddressLimiter(2, Duration.ofSeconds(60), now::get);
    assertThat(limiter.allow("a")).isTrue();
    assertThat(limiter.allow("a")).isTrue();
    assertThat(limiter.allow("a")).isFalse();
    // Another address has its own count.
    assertThat(limiter.allow("b")).isTrue();
    // A refusal is not counted, and the stretch runs from the first request.
    now.set(1_000 + 59_999);
    assertThat(limiter.allow("a")).isFalse();
    now.set(1_000 + 60_000);
    assertThat(limiter.allow("a")).isTrue();
    assertThat(limiter.allow("a")).isTrue();
    assertThat(limiter.allow("a")).isFalse();
    // The new stretch began at that request, not at the old one's start.
    now.set(1_000 + 119_999);
    assertThat(limiter.allow("a")).isFalse();
    now.set(1_000 + 120_000);
    assertThat(limiter.allow("a")).isTrue();

    assertThat(new AddressLimiter(0, Duration.ofSeconds(1)).allow("a")).isFalse();
    assertThat(new AddressLimiter(1, Duration.ofSeconds(1)).allow("a")).isTrue();
  }

  @Test
  void addressesWhoseStretchHasPassedAreForgottenOnceThereAreMany() {
    final AtomicLong now = new AtomicLong(0);
    final AddressLimiter limiter = new AddressLimiter(1, Duration.ofSeconds(10), now::get);
    for (int n = 0; n < AddressLimiter.SWEEP_AT - 1; n++) limiter.allow("old-" + n);
    now.set(5_000);
    limiter.allow("recent");
    assertThat(limiter.remembered()).isEqualTo(AddressLimiter.SWEEP_AT);
    // Nothing has passed yet: all are kept, and the one that asks is added.
    limiter.allow("one-more");
    assertThat(limiter.remembered()).isEqualTo(AddressLimiter.SWEEP_AT + 1);
    now.set(10_000);
    limiter.allow("new");
    // The old ones went; the two from 5 s and the new one stay.
    assertThat(limiter.remembered()).isEqualTo(3);
    assertThat(limiter.allow("recent")).isFalse();
  }

  @Test
  void theSweepRunsOnceThereAreSweepAtAddressesAndNotBefore() {
    final AtomicLong now = new AtomicLong(0);
    final AddressLimiter few = new AddressLimiter(1, Duration.ofSeconds(10), now::get);
    few.allow("a");
    now.set(20_000);
    // Few addresses: the one whose stretch has passed is still remembered.
    few.allow("b");
    assertThat(few.remembered()).isEqualTo(2);

    now.set(0);
    final AddressLimiter many = new AddressLimiter(1, Duration.ofSeconds(10), now::get);
    for (int n = 0; n < AddressLimiter.SWEEP_AT - 1; n++) many.allow("old-" + n);
    now.set(5_000);
    many.allow("recent");
    assertThat(many.remembered()).isEqualTo(AddressLimiter.SWEEP_AT);
    // Exactly SWEEP_AT remembered: the next request sweeps away every stretch that has passed.
    now.set(10_000);
    many.allow("new");
    assertThat(many.remembered()).isEqualTo(2);
  }

  @Test
  void aPictureIsKnownByItsTypeAndItsSizeReadFromTheHeader() throws Exception {
    final ByteArrayOutputStream png = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(7, 3, BufferedImage.TYPE_INT_RGB), "png", png);
    assertThat(Uploads.picture(png.toByteArray())).isTrue();
    assertThat(Uploads.pixels(png.toByteArray())).isEqualTo(21);

    final byte[] text = "not a picture".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    assertThat(Uploads.picture(text)).isFalse();
    assertThat(Uploads.pixels(text)).isZero();
    assertThat(Uploads.picture(new byte[0])).isFalse();
    assertThat(Uploads.pixels(new byte[0])).isZero();

    // A PNG's first bytes with nothing after them: a picture by type, but no size to read.
    final byte[] cut = java.util.Arrays.copyOf(png.toByteArray(), 12);
    assertThat(Uploads.picture(cut)).isTrue();
    assertThat(Uploads.pixels(cut)).isZero();
  }

  @Test
  void aHeaderThatDeclaresAHugePictureIsCountedWithoutDecodingIt() throws Exception {
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", out);
    final byte[] png = out.toByteArray();
    // Width and height are the two big-endian ints after the IHDR tag (bytes 16-23).
    png[16] = 0x00;
    png[17] = 0x01;
    png[18] = 0x00;
    png[19] = 0x00; // 65,536 wide
    png[20] = 0x00;
    png[21] = 0x01;
    png[22] = 0x00;
    png[23] = 0x00; // 65,536 high
    assertThat(Uploads.pixels(png)).isEqualTo(65_536L * 65_536L);
  }

  @Test
  void theDirectExecutorRunsOnTheCallingThread() {
    final DirectExecutorService direct = new DirectExecutorService();
    final Thread[] ran = new Thread[1];
    direct.execute(() -> ran[0] = Thread.currentThread());
    assertThat(ran[0]).isSameAs(Thread.currentThread());
    assertThat(direct.isShutdown()).isFalse();
    assertThat(direct.isTerminated()).isFalse();
    assertThat(direct.awaitTermination(1, TimeUnit.SECONDS)).isTrue();
    direct.shutdown();
    assertThat(direct.isShutdown()).isTrue();
    assertThat(direct.isTerminated()).isTrue();
    assertThat(new DirectExecutorService().shutdownNow()).isEmpty();
  }
}
