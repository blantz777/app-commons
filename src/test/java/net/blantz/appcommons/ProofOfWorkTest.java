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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ProofOfWorkTest {

  private final AtomicReference<Instant> now =
      new AtomicReference<>(Instant.parse("2026-12-16T12:00:00Z"));
  private final Clock clock =
      new Clock() {
        @Override
        public ZoneId getZone() {
          return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
          return this;
        }

        @Override
        public Instant instant() {
          return now.get();
        }
      };
  private final ProofOfWork proof = new ProofOfWork(8, Duration.ofMinutes(10), clock);

  /** What the page does: tries numbers until the hash starts with enough zero bits. */
  private static String solve(final String challenge, final int bits, final boolean right)
      throws Exception {
    for (long n = 0; ; n++) {
      final String answer = challenge + ":" + n;
      final byte[] hash =
          MessageDigest.getInstance("SHA-256").digest(answer.getBytes(StandardCharsets.UTF_8));
      if (ProofOfWork.zeroBits(hash) >= bits == right) return answer;
    }
  }

  /** An answer of exactly this many characters that does the work, its number padded with zeros. */
  private static String solveToLength(final String challenge, final int bits, final int length)
      throws Exception {
    for (long n = 0; ; n++) {
      final String digits = Long.toString(n);
      final int pad = length - challenge.length() - 1 - digits.length();
      final String answer = challenge + ":" + "0".repeat(pad) + digits;
      final byte[] hash =
          MessageDigest.getInstance("SHA-256").digest(answer.getBytes(StandardCharsets.UTF_8));
      if (ProofOfWork.zeroBits(hash) >= bits) return answer;
    }
  }

  @Test
  void anAnswerMayBeTwoHundredCharactersButNotOneMore() throws Exception {
    final String atLimit = solveToLength(proof.challenge(), 8, 200);
    assertThat(atLimit).hasSize(200);
    assertThat(proof.spend(atLimit)).isTrue();
    final String over = solveToLength(proof.challenge(), 8, 201);
    assertThat(over).hasSize(201);
    assertThat(proof.spend(over)).isFalse();
  }

  @Test
  void zeroBitsAreCountedFromTheFront() {
    assertThat(ProofOfWork.zeroBits(new byte[] {(byte) 0x80, 0})).isZero();
    assertThat(ProofOfWork.zeroBits(new byte[] {0x7F})).isEqualTo(1);
    assertThat(ProofOfWork.zeroBits(new byte[] {0x01})).isEqualTo(7);
    assertThat(ProofOfWork.zeroBits(new byte[] {0, 0x10})).isEqualTo(11);
    assertThat(ProofOfWork.zeroBits(new byte[] {0, 0})).isEqualTo(16);
  }

  @Test
  void anAnswerThatDoesTheWorkIsGoodOnce() throws Exception {
    assertThat(proof.bits()).isEqualTo(8);
    final String challenge = proof.challenge();
    assertThat(challenge).matches("[0-9a-f]{24}\\.\\d+\\.[0-9a-f]{32}");
    final String answer = solve(challenge, 8, true);
    assertThat(proof.spend(solve(challenge, 8, false))).isFalse();
    assertThat(proof.spend(answer)).isTrue();
    assertThat(proof.spend(answer)).isFalse();
    // Another number that also does the work doesn't make the challenge good again.
    final String again = solve(challenge + ":x", 8, true).replace(":x:", ":x");
    assertThat(proof.spend(again)).isFalse();
    // Each challenge is its own.
    assertThat(proof.challenge()).isNotEqualTo(challenge);
  }

  @Test
  void aChallengeLastsOnlySoLong() throws Exception {
    final String late = solve(proof.challenge(), 8, true);
    final String inTime = solve(proof.challenge(), 8, true);
    now.set(now.get().plus(Duration.ofMinutes(10)));
    assertThat(proof.spend(inTime)).isTrue();
    now.set(now.get().plusSeconds(1));
    assertThat(proof.spend(late)).isFalse();
    // What was answered is forgotten once it would have expired anyway.
    assertThat(proof.remembered()).isEqualTo(1);
    assertThat(proof.spend(solve(proof.challenge(), 8, true))).isTrue();
    assertThat(proof.remembered()).isEqualTo(1);
  }

  @Test
  void anAnsweredChallengeIsRememberedThroughItsLastSecond() throws Exception {
    assertThat(proof.spend(solve(proof.challenge(), 8, true))).isTrue();
    now.set(now.get().plus(Duration.ofMinutes(10)));
    assertThat(proof.spend(solve(proof.challenge(), 8, true))).isTrue();
    assertThat(proof.remembered()).isEqualTo(2);
  }

  @Test
  void onlyThisAppsOwnChallengesCount() throws Exception {
    final ProofOfWork other = new ProofOfWork(8, Duration.ofMinutes(10), clock);
    assertThat(proof.spend(solve(other.challenge(), 8, true))).isFalse();
    final String challenge = proof.challenge();
    final String[] parts = challenge.split("\\.", -1);
    // A later expiry under the old signature.
    final String longer = parts[0] + "." + (Long.parseLong(parts[1]) + 9) + "." + parts[2];
    assertThat(proof.spend(solve(longer, 8, true))).isFalse();
    assertThat(proof.spend(null)).isFalse();
    assertThat(proof.spend("")).isFalse();
    assertThat(proof.spend("no-colon")).isFalse();
    assertThat(proof.spend("a.b:1")).isFalse();
    assertThat(proof.spend("a.b.c.d:1")).isFalse();
    assertThat(proof.spend(challenge + ":" + "9".repeat(200))).isFalse();
  }

  @Test
  void askingForNoWorkLetsEverythingThrough() {
    final ProofOfWork off = new ProofOfWork(0, Duration.ofMinutes(10), clock);
    assertThat(off.spend(null)).isTrue();
    assertThat(off.spend("anything")).isTrue();
  }
}
