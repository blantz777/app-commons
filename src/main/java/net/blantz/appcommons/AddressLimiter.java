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

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Lets one address do something only so many times in a stretch of time, for the endpoints that
 * cost minutes of work. The count starts with an address's first request and starts again once the
 * stretch has passed. Kept in memory: a restart forgets it.
 *
 * <p>Give it {@link HomeNetwork#address}; the owner is the caller's to let through.
 */
public class AddressLimiter {

  /** How many addresses are remembered before the ones whose stretch has passed are dropped. */
  static final int SWEEP_AT = 10_000;

  private record Count(long since, int taken) {}

  private final int most;
  private final long stretch;
  private final LongSupplier now;
  private final ConcurrentHashMap<String, Count> counts = new ConcurrentHashMap<>();

  /**
   * Creates the limiter.
   *
   * @param most how many times one address may, in one stretch
   * @param stretch how long a stretch is
   */
  public AddressLimiter(final int most, final Duration stretch) {
    this(most, stretch, System::currentTimeMillis);
  }

  /**
   * Creates the limiter with a clock of its own, for tests.
   *
   * @param most how many times one address may, in one stretch
   * @param stretch how long a stretch is
   * @param now the time in milliseconds
   */
  public AddressLimiter(final int most, final Duration stretch, final LongSupplier now) {
    this.most = most;
    this.stretch = stretch.toMillis();
    this.now = now;
  }

  /**
   * Counts one more for an address, if it may.
   *
   * @param address who is asking
   * @return false if the address has had its share for now; nothing is counted then
   */
  public boolean allow(final String address) {
    final long time = now.getAsLong();
    if (counts.size() >= SWEEP_AT) counts.values().removeIf(c -> passed(c, time));
    final boolean[] allowed = {false};
    counts.compute(
        address,
        (a, c) -> {
          final Count current = c == null || passed(c, time) ? new Count(time, 0) : c;
          allowed[0] = current.taken() < most;
          return allowed[0] ? new Count(current.since(), current.taken() + 1) : current;
        });
    return allowed[0];
  }

  /** How many addresses are remembered. */
  int remembered() {
    return counts.size();
  }

  private boolean passed(final Count count, final long time) {
    return time - count.since() >= stretch;
  }
}
