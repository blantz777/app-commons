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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import net.blantz.appcommons.Makers.Visitor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class MakersTest {

  private static final String ANN = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
  private static final String BOB = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

  @TempDir Path tmp;
  private final AtomicReference<Visitor> who =
      new AtomicReference<>(new Visitor(ANN, "Ann", false));

  private Makers makers(final int most) {
    return new Makers(tmp.resolve("makers"), most, who::get);
  }

  private static String id(final int n) {
    return "00000000-0000-0000-0000-00000000000" + n;
  }

  @AfterEach
  void clear() {
    RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void onlyItsMakerOrTheHomeNetworkMayChangeACreation() throws Exception {
    final Makers makers = makers(10);
    makers.claim(id(1));
    assertThat(makers.may(id(1))).isTrue();
    assertThat(makers.by(id(1))).isEqualTo("Ann");
    assertThat(makers.keyOf(id(1))).isEqualTo(Makers.hash(ANN));
    assertThat(makers.keyOf(id(2))).isEmpty();
    // The file holds the key's hash, never the key.
    assertThat(Files.readString(tmp.resolve("makers").resolve(id(1) + ".json")))
        .contains(Makers.hash(ANN))
        .doesNotContain(ANN);

    who.set(new Visitor(BOB, "Bob", false));
    assertThat(makers.may(id(1))).isFalse();
    assertThat(makers.by(id(1))).isEqualTo("Ann");
    who.set(new Visitor("", "", false));
    assertThat(makers.may(id(1))).isFalse();
    who.set(new Visitor("", "", true));
    assertThat(makers.may(id(1))).isTrue();
    assertThat(makers.admin()).isTrue();
    // The home network may change it, but it is not its own.
    assertThat(makers.own(id(1))).isFalse();
    // What nobody claimed is the home network's alone.
    assertThat(makers.may(id(2))).isTrue();
    assertThat(makers.by(id(2))).isEmpty();
    who.set(new Visitor(ANN, "Ann", false));
    assertThat(makers.may(id(2))).isFalse();
    assertThat(makers.may("../" + id(1))).isFalse();
  }

  @Test
  void aVisitorWithoutAKeyClaimsNothingAndForgettingFreesACreation() {
    final Makers makers = makers(10);
    who.set(new Visitor("", "Nobody", false));
    makers.claim(id(1));
    assertThat(tmp.resolve("makers")).doesNotExist();
    who.set(new Visitor(ANN, "Ann", false));
    makers.claim("not-an-id");
    assertThat(tmp.resolve("makers")).doesNotExist();
    makers.forget(id(1)); // nothing there: fine
    makers.claim(id(1));
    assertThat(makers.may(id(1))).isTrue();
    makers.forget("../" + id(1));
    assertThat(makers.may(id(1))).isTrue();
    makers.forget(id(1));
    assertThat(makers.may(id(1))).isFalse();
    assertThat(makers.by(id(1))).isEmpty();
  }

  @Test
  void whatCantBeWrittenOrDeletedIsDoneWithout() throws Exception {
    // The folder is a file: nothing can be kept.
    Files.writeString(tmp.resolve("makers"), "x");
    final Makers makers = makers(10);
    makers.claim(id(1));
    assertThat(makers.may(id(1))).isFalse();
    // A claim that is a folder with something in it can't be deleted.
    final Makers other = new Makers(tmp.resolve("other"), 10, who::get);
    Files.createDirectories(tmp.resolve("other").resolve(id(2) + ".json").resolve("inside"));
    other.forget(id(2));
    assertThat(tmp.resolve("other").resolve(id(2) + ".json")).exists();
    assertThat(other.may(id(2))).isFalse();
  }

  @Test
  void aVisitorWithoutAKeyGivesUpNothingEvenOfWhatAnEmptyKeyOwns() throws Exception {
    final Makers makers = makers(1);
    // A file whose owner is the hash of no key at all: nobody without a key owns it.
    Files.createDirectories(tmp.resolve("makers"));
    Files.writeString(
        tmp.resolve("makers").resolve(id(1) + ".json"),
        "{\"owner\":\"" + Makers.hash("") + "\",\"by\":\"\",\"outside\":false}");
    who.set(new Visitor("", "", false));
    assertThat(makers.past(List.of(id(1)))).isEmpty();
  }

  @Test
  void aMakerGivesUpTheirOwnOldestPastTheLimit() {
    final Makers makers = makers(2);
    makers.claim(id(1));
    makers.claim(id(2));
    makers.claim(id(3));
    who.set(new Visitor(BOB, "Bob", false));
    makers.claim(id(4));
    makers.claim(id(5));
    final List<String> kept = List.of(id(5), id(4), id(3), id(2), id(1), id(9));
    // Bob keeps two: making one more drops his older one, never Ann's.
    assertThat(makers.past(kept)).containsExactly(id(4));
    who.set(new Visitor(ANN, "Ann", false));
    assertThat(makers.past(kept)).containsExactly(id(2), id(1));
    assertThat(makers.past(List.of(id(3)))).isEmpty();
    assertThat(makers.past(List.of())).isEmpty();
    who.set(new Visitor("", "", true));
    assertThat(makers.past(kept)).isEmpty();
    who.set(new Visitor(ANN, "Ann", false));
    assertThat(new Makers(tmp.resolve("makers"), 1, who::get).past(kept))
        .containsExactly(id(3), id(2), id(1));
    assertThat(new Makers(tmp.resolve("makers"), 0, who::get).past(kept))
        .containsExactly(id(3), id(2), id(1));
    assertThat(new Makers(tmp.resolve("makers"), 4, who::get).past(kept)).isEmpty();
  }

  @Test
  void theVisitorIsReadFromTheRequest() {
    assertThat(Visitor.current()).isEqualTo(new Visitor("", "", false));

    final MockHttpServletRequest direct = new MockHttpServletRequest();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(direct));
    assertThat(Visitor.current()).isEqualTo(new Visitor("", "", true));

    // Another machine on the home network is a visitor like any other (cluster-build#44).
    final MockHttpServletRequest neighbour = new MockHttpServletRequest();
    neighbour.setRemoteAddr("192.0.2.5");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(neighbour));
    assertThat(Visitor.current()).isEqualTo(new Visitor("", "", false));

    final MockHttpServletRequest proxied = new MockHttpServletRequest();
    proxied.addHeader("X-Forwarded-For", "203.0.113.9");
    proxied.addHeader(Makers.KEY_HEADER, ANN);
    proxied.addHeader(Makers.NAME_HEADER, "Zo%C3%AB%20\tB" + "x".repeat(60));
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(proxied));
    final Visitor v = Visitor.current();
    assertThat(v.admin()).isFalse();
    assertThat(v.key()).isEqualTo(ANN);
    assertThat(v.name()).startsWith("Zoë Bxx").hasSize(Makers.NAME_MAX);

    for (final String bad :
        new String[] {
          "short", "has spaces in it, too long", "x".repeat(101), "../../../etc/passwd"
        }) {
      final MockHttpServletRequest odd = new MockHttpServletRequest();
      odd.addHeader(Makers.KEY_HEADER, bad);
      odd.addHeader(Makers.NAME_HEADER, "%zz");
      RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(odd));
      assertThat(Visitor.current()).as(bad).isEqualTo(new Visitor("", "", true));
    }
    final MockHttpServletRequest edge = new MockHttpServletRequest();
    edge.addHeader(Makers.KEY_HEADER, "x".repeat(100));
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(edge));
    assertThat(Visitor.current().key()).hasSize(100);
    edge.removeHeader(Makers.KEY_HEADER);
    edge.addHeader(Makers.KEY_HEADER, "x".repeat(16));
    assertThat(Visitor.current().key()).hasSize(16);
  }

  @Test
  void withoutAVisitorOfItsOwnItReadsTheCurrentRequest() {
    final Makers makers = new Makers(tmp.resolve("m"), 10);
    final MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("X-Forwarded-For", "203.0.113.9");
    request.addHeader(Makers.KEY_HEADER, ANN);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    assertThat(makers.keyed()).isTrue();
    makers.claim(id(1));
    assertThat(makers.may(id(1))).isTrue();
    assertThat(makers.may(id(2))).isFalse();
  }

  @Test
  void aVisitorWithoutAKeyOwnsNothing() throws Exception {
    // Even a file stamped with the hash of no key at all is not theirs.
    Files.createDirectories(tmp.resolve("makers"));
    Files.writeString(
        tmp.resolve("makers").resolve(id(7) + ".json"),
        "{\"owner\":\"" + Makers.hash("") + "\",\"by\":\"\"}");
    who.set(new Visitor("", "", false));
    final Makers makers = makers(10);
    assertThat(makers.keyed()).isFalse();
    assertThat(makers.by(id(7))).isEmpty();
    assertThat(makers.own(id(7))).isFalse();
    assertThat(makers.may(id(7))).isFalse();
  }

  @Test
  void aCreationRemembersWhetherItWasMadeFromOutside() throws Exception {
    final Makers makers = makers(10);
    makers.claim(id(1));
    who.set(new Visitor(BOB, "Bob", true));
    makers.claim(id(2));
    // Made at home without a key: no maker at all.
    who.set(new Visitor("", "", true));
    makers.claim(id(3));
    // Kept before the app knew where a creation came from.
    Files.writeString(
        tmp.resolve("makers").resolve(id(4) + ".json"), "{\"owner\":\"x\",\"by\":\"Old\"}");
    assertThat(makers.outside(id(1))).isTrue();
    assertThat(makers.outside(id(2))).isFalse();
    assertThat(makers.outside(id(3))).isFalse();
    assertThat(makers.outside(id(4))).isFalse();
    assertThat(makers.by(id(4))).isEqualTo("Old");
    assertThat(makers.outside("not-an-id")).isFalse();
  }

  @Test
  void onlyAnIdNamesAMakersFile() throws Exception {
    final Makers makers = makers(10);
    assertThat(makers.admin()).isFalse();
    makers.claim(id(1));
    // A maker's file outside the makers' folder, where a made-up id would point.
    final Path stray = tmp.resolve("stray.json");
    Files.copy(tmp.resolve("makers").resolve(id(1) + ".json"), stray);
    assertThat(makers.own("../stray")).isFalse();
    makers.forget("../stray");
    assertThat(stray).exists();
    who.set(new Visitor("", "", true));
    assertThat(makers.admin()).isTrue();
  }

  @Test
  void anotherMachineAtHomeIsAVisitorButNotFromOutside() {
    // Not the owner, and not through the proxy either.
    who.set(new Visitor(BOB, "Bob", false));
    final Makers home = new Makers(tmp.resolve("makers"), 10, who::get, () -> false);
    assertThat(home.visiting()).isFalse();
    home.claim(id(1));
    assertThat(home.outside(id(1))).isFalse();
    assertThat(makers(10).visiting()).isTrue();

    // The makers Spring makes read the request: through the proxy or not.
    final Makers real = new Makers(tmp.resolve("makers"), 10);
    assertThat(real.visiting()).isFalse();
    final MockHttpServletRequest direct = new MockHttpServletRequest();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(direct));
    assertThat(real.visiting()).isFalse();
    assertThat(HomeNetwork.proxied(direct)).isFalse();
    final MockHttpServletRequest proxied = new MockHttpServletRequest();
    proxied.addHeader(HomeNetwork.FORWARDED, "203.0.113.7");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(proxied));
    assertThat(real.visiting()).isTrue();
  }
}
