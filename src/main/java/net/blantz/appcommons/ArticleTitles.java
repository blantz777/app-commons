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

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns an article's path in the {@link Library} into the name of what it is about, or into nothing
 * when the article is not about something in the story's world.
 */
public final class ArticleTitles {

  private static final Pattern EXTENSION = Pattern.compile("\\.[A-Za-z]{1,5}$");
  private static final Pattern BRACKETS = Pattern.compile("^(.*\\S)\\s*\\(([^()]*)\\)$");
  private static final String LEGENDS = "_Legends";

  /** A bracket that says the article is about a work, not something in the story's world. */
  private static final Pattern MEDIA =
      Pattern.compile(
          "(?i)episode|podcast|film|novel|comic|dvd|blu-ray|vhs|game|soundtrack|series|magazine"
              + "|book|album|audio|video|disambiguation|real world");

  /** Titles that are lists, indexes or the franchise's own name. */
  private static final Pattern NOT_A_THING =
      Pattern.compile(
          "(?i)^(list of|timeline of|unnamed|character index|star trek|star wars|depicting)\\b");

  /** A numbered issue of a comic or magazine: "Uncanny X-Men Vol 1 352". */
  private static final Pattern ISSUE = Pattern.compile("\\bVol \\d+\\b");

  private ArticleTitles() {}

  /**
   * The name of what an article is about.
   *
   * @param path the article's {@code path}: "memory-alpha/Deanna Troi.md"
   * @return the name ("Deanna Troi": no folder, extension, anchor or brackets), or empty when the
   *     article is a list, a work (an episode, a film, an issue of a comic), a subpage or has no
   *     title
   */
  public static Optional<String> name(final String path) {
    String title = EXTENSION.matcher(path.substring(path.lastIndexOf('/') + 1)).replaceFirst("");
    final int anchor = title.indexOf('#');
    if (anchor >= 0) title = title.substring(0, anchor);
    if (title.endsWith(LEGENDS)) title = title.substring(0, title.length() - LEGENDS.length());
    // A title kept as its web address has underscores for its spaces.
    if (title.indexOf(' ') < 0) title = title.replace('_', ' ');
    // Any other underscore stood for a colon or a slash: a subtitle or a subpage.
    if (title.indexOf('_') >= 0) return Optional.empty();
    for (Matcher m = BRACKETS.matcher(title); m.matches(); m = BRACKETS.matcher(title)) {
      if (MEDIA.matcher(m.group(2)).find()) return Optional.empty();
      title = m.group(1);
    }
    title = title.strip();
    if (title.isEmpty() || NOT_A_THING.matcher(title).find() || ISSUE.matcher(title).find()) {
      return Optional.empty();
    }
    return Optional.of(title);
  }
}
