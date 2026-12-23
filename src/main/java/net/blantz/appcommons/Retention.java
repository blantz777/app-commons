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
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * How long what a visitor from outside the home network made is kept. The apps are open to the
 * outside for demonstrations: a creation is safe for a while ({@code safe}), after that it gives
 * way when room is needed, and past {@code longest} it goes in any case. What the home network made
 * is kept, and so is anything something else still holds (a gift page that plays it).
 *
 * @param safe how long an outside creation is guaranteed
 * @param longest how long one is kept at most
 */
public record Retention(Duration safe, Duration longest) {

  /**
   * One kept creation.
   *
   * @param id its id
   * @param made when it was made
   * @param outside whether a visitor from outside made it
   * @param heldUntil until when something holds it whatever its age, or {@code null}
   */
  public record Item(String id, Instant made, boolean outside, @Nullable Instant heldUntil) {}

  /**
   * What may give way to something new.
   *
   * @param items what is kept
   * @param now the time
   * @return the ids of the outside creations past their guaranteed time, oldest first
   */
  public List<String> spare(final List<Item> items, final Instant now) {
    return past(items, now, safe);
  }

  /**
   * What goes whether or not room is needed.
   *
   * @param items what is kept
   * @param now the time
   * @return the ids of the outside creations kept as long as any is, oldest first
   */
  public List<String> over(final List<Item> items, final Instant now) {
    return past(items, now, longest);
  }

  private static List<String> past(final List<Item> items, final Instant now, final Duration age) {
    return items.stream()
        .filter(Item::outside)
        .filter(i -> !now.isBefore(i.made().plus(age)))
        .filter(i -> i.heldUntil() == null || !now.isBefore(i.heldUntil()))
        .sorted(Comparator.comparing(Item::made))
        .map(Item::id)
        .toList();
  }
}
