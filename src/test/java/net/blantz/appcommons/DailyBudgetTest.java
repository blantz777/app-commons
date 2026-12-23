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
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DailyBudgetTest {

  private final AtomicReference<Instant> now =
      new AtomicReference<>(Instant.parse("2026-12-16T23:59:00Z"));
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

  @Test
  void onlySoManyAreTakenInADayAndTheNextDayStartsAfresh() {
    final DailyBudget budget = new DailyBudget(null, 2, clock);
    assertThat(budget.left()).isEqualTo(2);
    assertThat(budget.take()).isTrue();
    assertThat(budget.take()).isTrue();
    assertThat(budget.left()).isZero();
    assertThat(budget.take()).isFalse();
    assertThat(budget.take()).isFalse();
    now.set(Instant.parse("2026-12-17T00:00:00Z"));
    assertThat(budget.left()).isEqualTo(2);
    assertThat(budget.take()).isTrue();
    assertThat(budget.left()).isEqualTo(1);
  }

  @Test
  void noneADayClosesIt() {
    final DailyBudget closed = new DailyBudget(null, 0, clock);
    assertThat(closed.left()).isZero();
    assertThat(closed.take()).isFalse();
  }

  @Test
  void aRestartDoesNotHandOutTheDayAgain(@TempDir final Path dir) throws Exception {
    final Path file = dir.resolve("kept").resolve("demo-day");
    final DailyBudget first = new DailyBudget(file, 3, clock);
    assertThat(first.take()).isTrue();
    assertThat(first.take()).isTrue();
    assertThat(Files.readString(file)).isEqualTo("2026-12-16 2");
    final DailyBudget second = new DailyBudget(file, 3, clock);
    assertThat(second.left()).isEqualTo(1);
    assertThat(second.take()).isTrue();
    assertThat(second.take()).isFalse();
    // A smaller limit after a restart leaves nothing, never less than nothing.
    assertThat(new DailyBudget(file, 1, clock).left()).isZero();
    // Started on a later day, yesterday's count is not today's.
    now.set(Instant.parse("2026-12-17T08:00:00Z"));
    assertThat(new DailyBudget(file, 3, clock).left()).isEqualTo(3);
  }

  @Test
  void aCountThatCantBeReadOrKeptStartsTheDayAfresh(@TempDir final Path dir) throws Exception {
    for (final String kept : new String[] {"", "nonsense", "2026-12-16", "2026-12-16 many"}) {
      final Path file = Files.writeString(dir.resolve("f"), kept);
      assertThat(new DailyBudget(file, 3, clock).left()).isEqualTo(3);
    }
    // A folder where the file should be: the count stays in memory.
    final Path folder = Files.createDirectories(dir.resolve("folder"));
    final DailyBudget budget = new DailyBudget(folder, 1, clock);
    assertThat(budget.take()).isTrue();
    assertThat(budget.take()).isFalse();
    // A file with no folder above it to make.
    final Path bare = Path.of("demo-day-test-" + System.nanoTime());
    try {
      assertThat(new DailyBudget(bare, 1, clock).take()).isTrue();
      assertThat(Files.readString(bare)).isEqualTo("2026-12-16 1");
    } finally {
      Files.deleteIfExists(bare);
    }
  }
}
