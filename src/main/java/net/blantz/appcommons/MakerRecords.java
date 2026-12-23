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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Who made what, for the owner alone (cluster-build#51): the address a creation was asked from, its
 * maker's hashed browser key and the time, one JSON line each in a file no page serves. A line
 * outlives its creation, so a picture reported after its maker deleted it can still be traced, and
 * goes after a set number of days ({@link #prune}).
 */
public class MakerRecords {

  private static final Logger log = LoggerFactory.getLogger(MakerRecords.class);

  /**
   * One creation's record.
   *
   * @param id the creation's id
   * @param when when it was asked for
   * @param address the address it was asked from, as the proxy saw it; empty for the home network
   * @param maker the hash of its maker's browser key ({@link Makers#hash}); empty for none
   * @param what the kind of creation ("poster", "song")
   */
  public record Entry(String id, Instant when, String address, String maker, String what) {}

  private final Path file;
  private final Duration keep;
  private final Clock clock;
  private final ObjectMapper mapper = new ObjectMapper();
  // One writer or reader of the file at a time; pruning reads while it holds it.
  private final ReentrantLock lock = new ReentrantLock();

  /**
   * Opens the records.
   *
   * @param file the file they are kept in
   * @param keep how long a record is kept
   */
  public MakerRecords(final Path file, final Duration keep) {
    this(file, keep, Clock.systemUTC());
  }

  /**
   * Opens the records with a clock of the caller's choosing, for tests.
   *
   * @param file the file they are kept in
   * @param keep how long a record is kept
   * @param clock the time
   */
  public MakerRecords(final Path file, final Duration keep, final Clock clock) {
    this.file = file;
    this.keep = keep;
    this.clock = clock;
  }

  /**
   * Records a creation. A record that can't be written is logged and the creation goes ahead: the
   * visitor is not to be stopped by the owner's bookkeeping.
   *
   * @param id the creation's id
   * @param address the address it was asked from
   * @param maker the hash of its maker's browser key
   * @param what the kind of creation
   */
  public void add(final String id, final String address, final String maker, final String what) {
    lock.lock();
    try {
      if (file.getParent() != null) Files.createDirectories(file.getParent());
      Files.writeString(
          file,
          line(new Entry(id, clock.instant(), address, maker, what)) + "\n",
          StandardCharsets.UTF_8,
          StandardOpenOption.CREATE,
          StandardOpenOption.APPEND);
    } catch (IOException e) {
      log.warn("MakerRecords: can't record {} -- {}", id, e.toString());
    } finally {
      lock.unlock();
    }
  }

  private String line(final Entry entry) throws IOException {
    final Map<String, String> fields = new LinkedHashMap<>();
    fields.put("id", entry.id());
    fields.put("when", entry.when().toString());
    fields.put("address", entry.address());
    fields.put("maker", entry.maker());
    fields.put("what", entry.what());
    return mapper.writeValueAsString(fields);
  }

  /**
   * The records still kept.
   *
   * @return them, oldest first; a line that can't be read is left out
   */
  public List<Entry> all() {
    final List<Entry> all = new ArrayList<>();
    final Instant oldest = clock.instant().minus(keep);
    lock.lock();
    try {
      for (final String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
        parse(line).filter(e -> !e.when().isBefore(oldest)).ifPresent(all::add);
      }
    } catch (NoSuchFileException ignored) {
      // Nothing has been recorded yet.
    } catch (IOException e) {
      log.warn("MakerRecords: can't read {} -- {}", file, e.toString());
    } finally {
      lock.unlock();
    }
    return all;
  }

  private Optional<Entry> parse(final String line) {
    try {
      final Map<?, ?> fields = mapper.readValue(line, Map.class);
      return Optional.of(
          new Entry(
              String.valueOf(fields.get("id")),
              Instant.parse(String.valueOf(fields.get("when"))),
              String.valueOf(fields.get("address")),
              String.valueOf(fields.get("maker")),
              String.valueOf(fields.get("what"))));
    } catch (IOException | RuntimeException e) {
      return Optional.empty();
    }
  }

  /**
   * A creation's record.
   *
   * @param id the creation's id
   * @return its newest record, if one is still kept
   */
  public Optional<Entry> find(final String id) {
    return all().stream().filter(e -> e.id().equals(id)).reduce((first, second) -> second);
  }

  /**
   * Drops the records past their time, rewriting the file without them.
   *
   * @return how many lines went
   */
  public int prune() {
    int dropped = 0;
    lock.lock();
    try {
      final int before = Files.readAllLines(file, StandardCharsets.UTF_8).size();
      final List<Entry> kept = all();
      if (kept.size() != before) {
        final StringBuilder text = new StringBuilder();
        for (final Entry entry : kept) text.append(line(entry)).append('\n');
        final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        dropped = before - kept.size();
      }
    } catch (NoSuchFileException ignored) {
      // Nothing has been recorded yet.
    } catch (IOException e) {
      log.warn("MakerRecords: can't prune {} -- {}", file, e.toString());
    } finally {
      lock.unlock();
    }
    return dropped;
  }
}
