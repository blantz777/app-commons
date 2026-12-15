package com.lantz.appcommons;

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
