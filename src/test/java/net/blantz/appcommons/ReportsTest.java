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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import net.blantz.appcommons.Reports.Report;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportsTest {

  private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

  @TempDir Path tmp;

  private final AtomicReference<Instant> time = new AtomicReference<>(NOW);

  private Reports reports(final Path dir) {
    return new Reports(
        dir,
        new Clock() {
          @Override
          public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
          }

          @Override
          public Clock withZone(final java.time.ZoneId zone) {
            return this;
          }

          @Override
          public Instant instant() {
            return time.get();
          }
        });
  }

  @Test
  void aReportedCreationIsHiddenAtOnceAndAfterARestart() throws IOException {
    final Path dir = tmp.resolve("reports");
    final Reports reports = reports(dir);
    assertThat(reports.hidden("abc-1")).isFalse();
    assertThat(reports.all()).isEmpty();

    assertThat(reports.report("abc-1", "203.0.113.7", " that's \n me ")).isTrue();
    assertThat(reports.hidden("abc-1")).isTrue();
    assertThat(reports.hidden("abc-2")).isFalse();
    final Report kept = new Report("abc-1", NOW, "203.0.113.7", "that's me");
    assertThat(reports.all()).containsExactly(kept);
    assertThat(dir.resolve("abc-1.json")).exists();
    assertThat(dir.resolve("abc-1.tmp")).doesNotExist();

    // A second report of the same one changes nothing.
    time.set(NOW.plusSeconds(60));
    assertThat(reports.report("abc-1", "198.51.100.1", "again")).isFalse();
    assertThat(reports.all()).containsExactly(kept);

    final Reports again = reports(dir);
    assertThat(again.hidden("abc-1")).isTrue();
    assertThat(again.all()).containsExactly(kept);
  }

  @Test
  void theReportsAreListedNewestFirst() throws IOException {
    final Reports reports = reports(tmp);
    reports.report("b", "", "");
    reports.report("a", "", "");
    time.set(NOW.plusSeconds(5));
    reports.report("c", "", "x".repeat(400));
    assertThat(reports.all().stream().map(Report::id)).containsExactly("c", "a", "b");
    assertThat(reports.all().get(0).reason()).isEqualTo("x".repeat(Reports.REASON_MAX));
    assertThat(reports.all().get(0).when()).isEqualTo(NOW.plusSeconds(5));
  }

  @Test
  void anIdThatIsAPathIsNotReported() throws IOException {
    final Reports reports = reports(tmp.resolve("r"));
    assertThat(reports.report("../x", "", "")).isFalse();
    assertThat(reports.report("", "", "")).isFalse();
    assertThat(reports.report("a".repeat(65), "", "")).isFalse();
    assertThat(reports.report("a".repeat(64), "", "")).isTrue();
    assertThat(reports.hidden("../x")).isFalse();
    assertThat(tmp.resolve("x.json")).doesNotExist();
    assertThat(reports.all()).hasSize(1);
  }

  @Test
  void aClearedReportIsForgotten() throws IOException {
    final Reports reports = reports(tmp);
    reports.report("abc", "", "");
    assertThat(reports.clear("abc")).isTrue();
    assertThat(reports.hidden("abc")).isFalse();
    assertThat(tmp.resolve("abc.json")).doesNotExist();
    assertThat(reports.clear("abc")).isFalse();
    assertThat(reports(tmp).all()).isEmpty();
    // Reported again afterwards, it is hidden again.
    assertThat(reports.report("abc", "", "")).isTrue();
    assertThat(reports.hidden("abc")).isTrue();
  }

  @Test
  void aReportThatCantBeWrittenHidesNothing() throws IOException {
    // A file where the folder should be.
    final Path blocked = tmp.resolve("file");
    Files.writeString(blocked, "x");
    final Reports reports = reports(blocked);
    assertThatThrownBy(() -> reports.report("abc", "", "")).isInstanceOf(IOException.class);
    assertThat(reports.hidden("abc")).isFalse();
    assertThat(reports.all()).isEmpty();
  }

  @Test
  void filesThatAreNoReportsAreSkipped() throws IOException {
    Files.writeString(tmp.resolve("broken.json"), "{nope", StandardCharsets.UTF_8);
    Files.writeString(
        tmp.resolve("odd.json"),
        "{\"id\": \"../odd\", \"when\": \"2026-12-17T10:00:00Z\", \"address\": \"\","
            + " \"reason\": \"\"}",
        StandardCharsets.UTF_8);
    Files.writeString(
        tmp.resolve("undated.json"),
        "{\"id\": \"undated\", \"when\": \"soon\", \"address\": \"\", \"reason\": \"\"}",
        StandardCharsets.UTF_8);
    Files.writeString(
        tmp.resolve("notes.txt"),
        "{\"id\": \"notes\", \"when\": \"2026-12-17T10:00:00Z\", \"address\": \"\","
            + " \"reason\": \"\"}",
        StandardCharsets.UTF_8);
    Files.writeString(
        tmp.resolve("good.json"),
        "{\"id\": \"good\", \"when\": \"2026-12-17T09:00:00Z\", \"address\": \"a\","
            + " \"reason\": \"r\"}",
        StandardCharsets.UTF_8);
    final Reports reports = reports(tmp);
    assertThat(reports.all())
        .containsExactly(new Report("good", Instant.parse("2026-12-17T09:00:00Z"), "a", "r"));
    assertThat(reports.hidden("notes")).isFalse();
    assertThat(reports.hidden("undated")).isFalse();
  }

  @Test
  void theEverydayConstructorUsesTheRealTime() throws IOException {
    final Reports reports = new Reports(tmp);
    final Instant before = Instant.now().minusSeconds(1);
    reports.report("abc", "", "");
    assertThat(reports.all().get(0).when()).isBetween(before, Instant.now().plusSeconds(1));
  }
}
