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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * How many things may be made in a day, by everyone it is asked for together: the ceiling on what
 * visitors from outside cost the machines, however many addresses they come from. The count is kept
 * in a small file, so a restart doesn't hand out the day again; the day is the clock's own.
 */
public class DailyBudget {

  private static final Logger log = LoggerFactory.getLogger(DailyBudget.class);

  private final @Nullable Path file;
  private final int most;
  private final Clock clock;
  private final Object lock = new Object();
  private LocalDate day = LocalDate.MIN;
  private int used;

  /**
   * Creates the budget.
   *
   * @param file where the day's count is kept, or {@code null} to keep it in memory only
   * @param most how many a day; 0 closes it
   * @param clock tells the day
   */
  public DailyBudget(final @Nullable Path file, final int most, final Clock clock) {
    this.file = file;
    this.most = most;
    this.clock = clock;
    read();
  }

  /**
   * Takes one of today's, if any is left.
   *
   * @return false if today's are used up
   */
  public boolean take() {
    boolean taken = false;
    synchronized (lock) {
      if (left() > 0) {
        used++;
        write();
        taken = true;
      }
    }
    return taken;
  }

  /**
   * How many are left today.
   *
   * @return the number, never negative
   */
  public int left() {
    synchronized (lock) {
      final LocalDate today = LocalDate.now(clock);
      if (!today.equals(day)) {
        day = today;
        used = 0;
      }
      return Math.max(0, most - used);
    }
  }

  private void read() {
    if (file == null) return;
    try {
      final String[] kept = Files.readString(file).strip().split(" ", -1);
      day = LocalDate.parse(kept[0]);
      used = Integer.parseInt(kept[1]);
    } catch (IOException | RuntimeException e) {
      // Nothing kept yet, or nothing readable: the day starts afresh.
      log.debug("DailyBudget: nothing read from {} -- {}", file, e.toString());
    }
  }

  private void write() {
    if (file == null) return;
    try {
      if (file.getParent() != null) Files.createDirectories(file.getParent());
      Files.writeString(file, day + " " + used, StandardCharsets.UTF_8);
    } catch (IOException e) {
      log.warn("DailyBudget: can't keep the count in {} -- {}", file, e.toString());
    }
  }
}
