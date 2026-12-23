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

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/**
 * A little work a browser does before it makes something, so that a script can't make things as
 * fast as it can send requests. The app hands out a challenge; the page looks for a number that,
 * hashed with it (SHA-256 of {@code challenge:number}), starts with so many zero bits, which takes
 * a browser a moment; the app checks the answer with one hash. A challenge is the app's own
 * (signed, so nothing is kept until it is answered), lasts a few minutes and is good once. No
 * picture to solve, and no other company sees the visitor.
 */
public class ProofOfWork {

  /** The header a request carries its answer in: {@code challenge:number}. */
  public static final String HEADER = "X-Proof";

  private static final String HMAC = "HmacSHA256";
  private static final int MAX_LENGTH = 200;

  private final int bits;
  private final Duration life;
  private final Clock clock;
  private final byte[] secret = new byte[32];
  private final SecureRandom random = new SecureRandom();

  /** The challenges answered, until each would have expired anyway. */
  private final Map<String, Long> spent = new ConcurrentHashMap<>();

  /**
   * Creates the check.
   *
   * @param bits how many zero bits an answer's hash starts with; each one more doubles the work,
   *     and 0 asks for none
   * @param life how long a challenge can be answered
   * @param clock tells the time
   */
  public ProofOfWork(final int bits, final Duration life, final Clock clock) {
    this.bits = bits;
    this.life = life;
    this.clock = clock;
    random.nextBytes(secret);
  }

  /**
   * How much work is asked for.
   *
   * @return the zero bits an answer's hash starts with
   */
  public int bits() {
    return bits;
  }

  /**
   * A new challenge.
   *
   * @return it: random, the second it expires, and the app's signature of both
   */
  public String challenge() {
    final byte[] salt = new byte[12];
    random.nextBytes(salt);
    final String body =
        HexFormat.of().formatHex(salt) + "." + clock.instant().plus(life).getEpochSecond();
    return body + "." + sign(body);
  }

  /**
   * Checks an answer and uses its challenge up.
   *
   * @param proof {@code challenge:number}, as the request's {@value #HEADER} carried it
   * @return true if the challenge is this app's, in time and not answered before, and the number
   *     does the work; always true when no work is asked for
   */
  public boolean spend(final @Nullable String proof) {
    if (bits <= 0) return true;
    if (proof == null || proof.length() > MAX_LENGTH) return false;
    final int colon = proof.indexOf(':');
    final String challenge = colon < 0 ? "" : proof.substring(0, colon);
    final String[] parts = challenge.split("\\.", -1);
    if (parts.length != 3 || !same(sign(parts[0] + "." + parts[1]), parts[2])) return false;
    final long now = clock.instant().getEpochSecond();
    // Signed by this app, so the second part is a number.
    final long expires = Long.parseLong(parts[1]);
    if (expires < now || zeroBits(sha256(proof)) < bits) return false;
    spent.values().removeIf(end -> end < now);
    return spent.putIfAbsent(challenge, expires) == null;
  }

  /** How many answered challenges are remembered, so that none is good twice. */
  int remembered() {
    return spent.size();
  }

  /** How many zero bits a hash starts with. */
  static int zeroBits(final byte[] hash) {
    int zeros = 0;
    for (final byte b : hash) {
      if (b != 0) return zeros + Integer.numberOfLeadingZeros(b & 0xFF) - 24;
      zeros += 8;
    }
    return zeros;
  }

  private static boolean same(final String a, final String b) {
    return MessageDigest.isEqual(
        a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }

  private String sign(final String body) {
    try {
      final Mac mac = Mac.getInstance(HMAC);
      mac.init(new SecretKeySpec(secret, HMAC));
      return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)), 0, 16);
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      throw new IllegalStateException(e);
    }
  }

  private static byte[] sha256(final String text) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
