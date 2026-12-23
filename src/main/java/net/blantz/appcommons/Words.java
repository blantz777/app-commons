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

import org.jspecify.annotations.Nullable;

/** Text a visitor typed, made safe to keep and show. */
public final class Words {

  private Words() {}

  /**
   * One line of text: control characters and runs of white space become a single space, the ends
   * are trimmed, and it is cut to a length.
   *
   * @param value what was typed, or null
   * @param max the most characters kept
   * @return the line; empty for null
   */
  public static String clean(final @Nullable String value, final int max) {
    if (value == null) return "";
    final String oneLine = value.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
    return oneLine.substring(0, Math.min(oneLine.length(), max)).strip();
  }
}
