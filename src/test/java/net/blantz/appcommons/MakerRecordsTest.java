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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import net.blantz.appcommons.MakerRecords.Entry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MakerRecordsTest {

  private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");
  private static final Duration DAY = Duration.ofDays(1);

  @TempDir Path tmp;

  private final AtomicReference<Instant> time = new AtomicReference<>(NOW);

  private MakerRecords records(final Path file) {
    return new MakerRecords(
        file,
        Duration.ofDays(30),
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
            return time.get();
          }
        });
  }

  @Test
  void aCreationIsRecordedOneLineEach() throws IOException {
    final Path file = tmp.resolve("made").resolve("records.jsonl");
    final MakerRecords records = records(file);
    assertThat(records.all()).isEmpty();
    assertThat(records.find("p1")).isEmpty();
    assertThat(records.prune()).isZero();

    records.add("p1", "203.0.113.7", "hash1", "poster");
    time.set(NOW.plus(DAY));
    records.add("p2", "", "", "song");
    assertThat(Files.readAllLines(file, StandardCharsets.UTF_8))
        .containsExactly(
            "{\"id\":\"p1\",\"when\":\"2026-12-17T10:00:00Z\",\"address\":\"203.0.113.7\","
                + "\"maker\":\"hash1\",\"what\":\"poster\"}",
            "{\"id\":\"p2\",\"when\":\"2026-12-18T10:00:00Z\",\"address\":\"\",\"maker\":\"\","
                + "\"what\":\"song\"}");
    final Entry first = new Entry("p1", NOW, "203.0.113.7", "hash1", "poster");
    final Entry second = new Entry("p2", NOW.plus(DAY), "", "", "song");
    assertThat(records(file).all()).containsExactly(first, second);
    assertThat(records.find("p2")).contains(second);
    assertThat(records.find("p3")).isEmpty();
  }

  @Test
  void theNewestRecordOfAnIdIsFound() {
    final MakerRecords records = records(tmp.resolve("r.jsonl"));
    records.add("p1", "a", "m", "poster");
    time.set(NOW.plusSeconds(9));
    records.add("p1", "b", "m", "poster");
    assertThat(records.find("p1"))
        .contains(new Entry("p1", NOW.plusSeconds(9), "b", "m", "poster"));
  }

  @Test
  void aRecordGoesAfterItsTime() throws IOException {
    final Path file = tmp.resolve("r.jsonl");
    final MakerRecords records = records(file);
    records.add("old", "a", "m", "poster");
    time.set(NOW.plus(DAY));
    records.add("new", "b", "m", "poster");

    // Thirty days to the second after the first: still kept, and nothing to prune.
    time.set(NOW.plus(Duration.ofDays(30)));
    assertThat(records.all()).hasSize(2);
    assertThat(records.prune()).isZero();
    assertThat(Files.readAllLines(file)).hasSize(2);

    time.set(NOW.plus(Duration.ofDays(30)).plusSeconds(1));
    assertThat(records.all().stream().map(Entry::id)).containsExactly("new");
    assertThat(records.find("old")).isEmpty();
    // Not read is not yet gone from the file: pruning rewrites it.
    assertThat(Files.readAllLines(file)).hasSize(2);
    assertThat(records.prune()).isEqualTo(1);
    assertThat(Files.readAllLines(file, StandardCharsets.UTF_8))
        .containsExactly(
            "{\"id\":\"new\",\"when\":\"2026-12-18T10:00:00Z\",\"address\":\"b\",\"maker\":\"m\","
                + "\"what\":\"poster\"}");
    assertThat(tmp.resolve("r.jsonl.tmp")).doesNotExist();
    assertThat(records.prune()).isZero();

    time.set(NOW.plus(Duration.ofDays(40)));
    assertThat(records.prune()).isEqualTo(1);
    assertThat(Files.readString(file)).isEmpty();
  }

  @Test
  void aLineThatCantBeReadIsLeftOutAndPrunedAway() throws IOException {
    final Path file = tmp.resolve("r.jsonl");
    Files.writeString(
        file, "not json\n{\"id\":\"x\",\"when\":\"never\"}\n\n", StandardCharsets.UTF_8);
    final MakerRecords records = records(file);
    records.add("p1", "a", "m", "poster");
    assertThat(records.all()).containsExactly(new Entry("p1", NOW, "a", "m", "poster"));
    assertThat(records.prune()).isEqualTo(3);
    assertThat(Files.readAllLines(file)).hasSize(1);
  }

  @Test
  void aRecordThatCantBeWrittenStopsNothing() throws IOException {
    // A folder where the file should be: nothing is written, read or pruned, and nothing thrown.
    final Path dir = tmp.resolve("r.jsonl");
    Files.createDirectories(dir);
    final MakerRecords records = records(dir);
    records.add("p1", "a", "m", "poster");
    assertThat(records.all()).isEmpty();
    assertThat(records.prune()).isZero();
    // A file where the folder should be.
    final Path blocked = tmp.resolve("file");
    Files.writeString(blocked, "x");
    records(blocked.resolve("r.jsonl")).add("p1", "a", "m", "poster");
    assertThat(Files.readString(blocked)).isEqualTo("x");
    // A bare file name has no folder to make.
    final Path bare = Path.of("maker-records-test-" + System.nanoTime() + ".jsonl");
    try {
      records(bare).add("p1", "a", "m", "poster");
      assertThat(records(bare).all()).hasSize(1);
    } finally {
      Files.deleteIfExists(bare);
    }
  }

  @Test
  void theEverydayConstructorUsesTheRealTime() {
    final MakerRecords records = new MakerRecords(tmp.resolve("r.jsonl"), Duration.ofHours(1));
    final Instant before = Instant.now().minusSeconds(1);
    records.add("p1", "a", "m", "poster");
    assertThat(records.find("p1").orElseThrow().when())
        .isBetween(before, Instant.now().plusSeconds(1));
  }

  @Test
  void theFileIsFreeAgainAfterEachUse() throws Exception {
    final Path file = tmp.resolve("r.jsonl");
    final MakerRecords records = records(file);
    records.add("p1", "a", "m", "poster");
    records.all();
    records.prune();
    time.set(NOW.plus(Duration.ofDays(40)));
    records.prune();
    // A failed write and a failed prune give the file back too.
    final MakerRecords blocked = records(tmp.resolve("dir"));
    Files.createDirectories(tmp.resolve("dir"));
    blocked.add("p1", "a", "m", "poster");
    // Another thread gets its turn after every one of them.
    for (final MakerRecords used : java.util.List.of(records, blocked)) {
      final Thread other =
          new Thread(
              () -> {
                used.add("p2", "a", "m", "poster");
                used.all();
                used.prune();
              });
      other.start();
      other.join(5000);
      assertThat(other.isAlive()).isFalse();
    }
  }

  @Test
  void pruningWithNothingToDropLeavesTheFileAlone() throws IOException {
    final Path file = tmp.resolve("r.jsonl");
    final MakerRecords records = records(file);
    records.add("p1", "a", "m", "poster");
    final java.nio.file.attribute.FileTime old =
        java.nio.file.attribute.FileTime.from(NOW.minusSeconds(86_400));
    Files.setLastModifiedTime(file, old);
    assertThat(records.prune()).isZero();
    assertThat(Files.getLastModifiedTime(file)).isEqualTo(old);
  }

  @Test
  void aPruneThatCantWriteDropsNothing() throws IOException {
    final Path file = tmp.resolve("r.jsonl");
    final MakerRecords records = records(file);
    records.add("old", "a", "m", "poster");
    // A folder where the rewritten file would go.
    Files.createDirectories(tmp.resolve("r.jsonl.tmp"));
    time.set(NOW.plus(Duration.ofDays(40)));
    assertThat(records.prune()).isZero();
    assertThat(Files.readAllLines(file)).hasSize(1);
  }
}
