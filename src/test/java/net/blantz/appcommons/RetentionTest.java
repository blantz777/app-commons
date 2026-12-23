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

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import net.blantz.appcommons.Retention.Item;
import org.junit.jupiter.api.Test;

class RetentionTest {

  private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");
  private final Retention retention = new Retention(Duration.ofHours(24), Duration.ofDays(7));

  private static Item item(final String id, final long hoursOld, final boolean outside) {
    return new Item(id, NOW.minus(Duration.ofHours(hoursOld)), outside, null);
  }

  @Test
  void anOutsideCreationGivesWayOnceItsGuaranteedTimeIsUp() {
    final List<Item> items =
        List.of(
            item("young", 23, true),
            item("day", 24, true),
            item("home", 500, false),
            item("week", 168, true),
            item("older", 30, true));
    // Oldest first: the one that goes first.
    assertThat(retention.spare(items, NOW)).containsExactly("week", "older", "day");
    assertThat(retention.spare(items, NOW.minusSeconds(1))).containsExactly("week", "older");
    assertThat(retention.over(items, NOW)).containsExactly("week");
    assertThat(retention.over(items, NOW.minusSeconds(1))).isEmpty();
    assertThat(retention.spare(List.of(), NOW)).isEmpty();
  }

  @Test
  void whatSomethingStillHoldsIsKeptUntilItLetsGo() {
    final Instant made = NOW.minus(Duration.ofDays(20));
    final List<Item> items =
        List.of(
            new Item("held", made, true, NOW.plusSeconds(1)),
            new Item("let-go", made.plusSeconds(5), true, NOW),
            new Item("home", made, false, NOW.minusSeconds(9)));
    assertThat(retention.spare(items, NOW)).containsExactly("let-go");
    assertThat(retention.over(items, NOW)).containsExactly("let-go");
    assertThat(retention.over(items, NOW.plusSeconds(1))).containsExactly("held", "let-go");
  }
}
