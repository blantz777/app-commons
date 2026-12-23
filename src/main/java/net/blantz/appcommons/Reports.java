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

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The creations someone asked to have taken down (cluster-build#51). Anyone may report one, with no
 * account and no reason asked: it is hidden at once, from everyone but the home network, and stays
 * hidden until the owner looks at it and either deletes it or puts it back. One file per report,
 * {@code <id>.json}, so a restart forgets nothing.
 */
public class Reports {

  private static final Logger log = LoggerFactory.getLogger(Reports.class);

  /** The longest reason kept. */
  public static final int REASON_MAX = 300;

  private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

  /**
   * One report.
   *
   * @param id the creation's id
   * @param when when it was reported
   * @param address the address the report came from, as the proxy saw it; empty if unknown
   * @param reason what the visitor wrote; empty for nothing
   */
  public record Report(String id, Instant when, String address, String reason) {}

  private final Path dir;
  private final Clock clock;
  private final ObjectMapper mapper = new ObjectMapper();
  private final Map<String, Report> reported = new ConcurrentHashMap<>();

  /**
   * Opens the reports, reading those already kept.
   *
   * @param dir where the reports are kept
   */
  public Reports(final Path dir) {
    this(dir, Clock.systemUTC());
  }

  /**
   * Opens the reports with a clock of the caller's choosing, for tests.
   *
   * @param dir where the reports are kept
   * @param clock the time
   */
  public Reports(final Path dir, final Clock clock) {
    this.dir = dir;
    this.clock = clock;
    try (Stream<Path> files = Files.list(dir)) {
      for (final Path file : files.filter(f -> f.toString().endsWith(".json")).toList()) {
        read(file).ifPresent(r -> reported.put(r.id(), r));
      }
    } catch (NoSuchFileException ignored) {
      // Nothing has been reported yet.
    } catch (IOException e) {
      log.warn("Reports: can't list {} -- {}", dir, e.toString());
    }
  }

  private Optional<Report> read(final Path file) {
    try {
      final Map<?, ?> kept = mapper.readValue(file.toFile(), Map.class);
      final String id = String.valueOf(kept.get("id"));
      if (!ID.matcher(id).matches()) return Optional.empty();
      return Optional.of(
          new Report(
              id,
              Instant.parse(String.valueOf(kept.get("when"))),
              String.valueOf(kept.get("address")),
              String.valueOf(kept.get("reason"))));
    } catch (IOException | RuntimeException e) {
      log.warn("Reports: can't read {} -- {}", file, e.toString());
      return Optional.empty();
    }
  }

  /**
   * Reports a creation: from now on it is {@link #hidden}.
   *
   * @param id the creation's id
   * @param address the address the report came from; empty if unknown
   * @param reason what the visitor wrote; cut to {@link #REASON_MAX}
   * @return false when it was reported already, or the id is none this keeps
   * @throws IOException if the report can't be written
   */
  public boolean report(final String id, final String address, final String reason)
      throws IOException {
    if (!ID.matcher(id).matches()) return false;
    final Report report = new Report(id, clock.instant(), address, Words.clean(reason, REASON_MAX));
    if (reported.putIfAbsent(id, report) != null) return false;
    try {
      Files.createDirectories(dir);
      final Path tmp = dir.resolve(id + ".tmp");
      mapper.writeValue(
          tmp.toFile(),
          Map.of(
              "id", report.id(),
              "when", report.when().toString(),
              "address", report.address(),
              "reason", report.reason()));
      Files.move(tmp, dir.resolve(id + ".json"), StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      // Hidden only if it will still be hidden after a restart.
      reported.remove(id);
      throw e;
    }
    log.warn("REPORTED: creation {} from address '{}'", id, report.address());
    return true;
  }

  /**
   * Whether a creation was reported and not yet put back.
   *
   * @param id the creation's id
   * @return true if it is to be shown to the home network only
   */
  public boolean hidden(final String id) {
    return reported.containsKey(id);
  }

  /**
   * The reports waiting for the owner.
   *
   * @return them, newest first
   */
  public List<Report> all() {
    final List<Report> all = new ArrayList<>(reported.values());
    all.sort(Comparator.comparing(Report::when).reversed().thenComparing(Report::id));
    return all;
  }

  /**
   * Forgets a report: the owner put the creation back, or it is gone.
   *
   * @param id the creation's id
   * @return whether there was a report
   * @throws IOException if its file can't be deleted
   */
  public boolean clear(final String id) throws IOException {
    if (reported.remove(id) == null) return false;
    Files.deleteIfExists(dir.resolve(id + ".json"));
    return true;
  }
}
