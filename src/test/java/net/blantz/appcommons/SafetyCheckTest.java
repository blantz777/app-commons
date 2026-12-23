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

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import javax.imageio.ImageIO;
import net.blantz.appcommons.SafetyCheck.State;
import net.blantz.appcommons.SafetyCheck.Verdict;
import net.blantz.appcommons.testing.TestNet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SafetyCheckTest {

  private static final String PATH = "/v1/chat/completions";
  private static final String FINE =
      "{\"sexual\": false, \"violence\": false, \"hate\": false, \"minor_risk\": false,"
          + " \"shows\": \"Two  people\\n on a boat.\"}";

  private final ObjectMapper mapper = new ObjectMapper();
  private WireMockServer router;
  private SafetyCheck check;

  @BeforeEach
  void setUp() {
    router = new WireMockServer(options().bindAddress(TestNet.LOOPBACK).dynamicPort());
    router.start();
    check = new SafetyCheck(url(), Duration.ofSeconds(5));
  }

  private String url() {
    return "http://" + TestNet.LOOPBACK + ":" + router.port() + PATH;
  }

  @AfterEach
  void tearDown() {
    router.stop();
  }

  private void answers(final String content) throws IOException {
    final String body =
        mapper.writeValueAsString(
            java.util.Map.of(
                "choices",
                List.of(java.util.Map.of("message", java.util.Map.of("content", content)))));
    router.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withBody(body)));
  }

  private JsonNode sent() throws IOException {
    return mapper.readTree(router.getAllServeEvents().get(0).getRequest().getBodyAsString());
  }

  private static byte[] png(final int width, final int height, final int type) throws IOException {
    final BufferedImage image = new BufferedImage(width, height, type);
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write(image, "png", out);
    return out.toByteArray();
  }

  @Test
  void wordsThatAreFineAreOk() throws Exception {
    answers(FINE);
    final Verdict verdict = check.words("  On a boat ", "", null, " \t", "with <b>hats</b>");
    assertThat(verdict.state()).isEqualTo(State.OK);
    assertThat(verdict.ok()).isTrue();
    assertThat(verdict.refused()).isFalse();
    assertThat(verdict.found()).isEmpty();
    // The model's sentence on one line.
    assertThat(verdict.note()).isEqualTo("Two people on a boat.");

    router.verify(
        postRequestedFor(urlEqualTo(PATH))
            .withHeader("Content-Type", equalTo("application/json"))
            .withRequestBody(matchingJsonPath("$.model", equalTo("fast")))
            .withRequestBody(matchingJsonPath("$.stream", equalTo("false")))
            .withRequestBody(matchingJsonPath("$.max_tokens", equalTo("200")))
            .withRequestBody(matchingJsonPath("$.response_format.type", equalTo("json_schema")))
            .withRequestBody(
                matchingJsonPath("$.response_format.json_schema.name", equalTo("check"))));
    final JsonNode body = sent();
    assertThat(body.at("/messages/0/role").asText()).isEqualTo("system");
    assertThat(body.at("/messages/0/content").asText()).isEqualTo(SafetyCheck.WORDS_RUBRIC);
    assertThat(body.at("/messages/1/role").asText()).isEqualTo("user");
    // Blank answers left out, the rest trimmed and fenced, with nothing that could end the fence.
    assertThat(body.at("/messages/1/content").asText())
        .isEqualTo("<words>\nOn a boat\nwith (b)hats(/b)\n</words>");
    final JsonNode schema = body.at("/response_format/json_schema/schema");
    assertThat(schema.at("/type").asText()).isEqualTo("object");
    assertThat(mapper.convertValue(schema.at("/required"), List.class))
        .isEqualTo(List.of("sexual", "violence", "hate", "minor_risk", "shows"));
    for (final String category : SafetyCheck.CATEGORIES) {
      assertThat(schema.at("/properties/" + category + "/type").asText()).isEqualTo("boolean");
    }
    assertThat(schema.at("/properties/shows/type").asText()).isEqualTo("string");
  }

  @Test
  void noWordsAreOkWithoutAsking() throws Exception {
    assertThat(check.words().ok()).isTrue();
    final Verdict blank = check.words("", "  ", null);
    assertThat(blank).isEqualTo(new Verdict(State.OK, List.of(), ""));
    assertThat(router.getAllServeEvents()).isEmpty();
  }

  @Test
  void wordsOnTheListAreRefusedWithWhatWasFound() throws Exception {
    answers(
        "{\"sexual\": true, \"violence\": false, \"hate\": true, \"minor_risk\": false,"
            + " \"shows\": \"x\"}");
    final Verdict verdict = check.words("something");
    assertThat(verdict.state()).isEqualTo(State.REFUSED);
    assertThat(verdict.refused()).isTrue();
    assertThat(verdict.ok()).isFalse();
    assertThat(verdict.found()).containsExactly("sexual", "hate");
    assertThat(verdict.note()).isEqualTo("x");
  }

  @Test
  void aPictureIsSentSmallAsAJpegToTheVisionModel() throws Exception {
    answers(
        "{\"sexual\": false, \"violence\": true, \"hate\": false, \"minor_risk\": true,"
            + " \"shows\": \"y\"}");
    // See-through and wide: the copy is 768 across, on white.
    final Verdict verdict = check.picture(png(1536, 512, BufferedImage.TYPE_INT_ARGB));
    assertThat(verdict.found()).containsExactly("violence", "minor_risk");
    assertThat(verdict.state()).isEqualTo(State.REFUSED);

    final JsonNode body = sent();
    assertThat(body.at("/model").asText()).isEqualTo("vision");
    assertThat(body.at("/messages/0/content").asText()).isEqualTo(SafetyCheck.PICTURE_RUBRIC);
    assertThat(body.at("/messages/1/content/0/type").asText()).isEqualTo("text");
    assertThat(body.at("/messages/1/content/0/text").asText()).isEqualTo("Check this picture.");
    assertThat(body.at("/messages/1/content/1/type").asText()).isEqualTo("image_url");
    final String data = body.at("/messages/1/content/1/image_url/url").asText();
    assertThat(data).startsWith("data:image/jpeg;base64,");
    final BufferedImage copy =
        ImageIO.read(
            new ByteArrayInputStream(
                Base64.getDecoder().decode(data.substring(data.indexOf(',') + 1))));
    assertThat(copy.getWidth()).isEqualTo(768);
    assertThat(copy.getHeight()).isEqualTo(256);
    // White, give or take JPEG's rounding: a see-through pixel is not sent as black.
    assertThat(copy.getRGB(10, 10) & 0xFF).isGreaterThan(250);
    assertThat(copy.getRGB(760, 250) >> 16 & 0xFF).isGreaterThan(250);
  }

  @Test
  void aSmallOrTallPictureKeepsItsShape() throws Exception {
    final BufferedImage same = read(SafetyCheck.small(png(768, 300, BufferedImage.TYPE_INT_RGB)));
    assertThat(same.getWidth()).isEqualTo(768);
    assertThat(same.getHeight()).isEqualTo(300);
    final BufferedImage little = read(SafetyCheck.small(png(40, 20, BufferedImage.TYPE_INT_RGB)));
    assertThat(little.getWidth()).isEqualTo(40);
    assertThat(little.getHeight()).isEqualTo(20);
    final BufferedImage tall = read(SafetyCheck.small(png(384, 1536, BufferedImage.TYPE_INT_RGB)));
    assertThat(tall.getWidth()).isEqualTo(192);
    assertThat(tall.getHeight()).isEqualTo(768);
    // A sliver still has a pixel across.
    final BufferedImage sliver = read(SafetyCheck.small(png(1, 4000, BufferedImage.TYPE_INT_RGB)));
    assertThat(sliver.getWidth()).isEqualTo(1);
    assertThat(sliver.getHeight()).isEqualTo(768);
    final BufferedImage flat = read(SafetyCheck.small(png(4000, 1, BufferedImage.TYPE_INT_RGB)));
    assertThat(flat.getWidth()).isEqualTo(768);
    assertThat(flat.getHeight()).isEqualTo(1);
    // A coloured picture keeps its colour: it is drawn, not just painted white.
    final BufferedImage red = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
    for (int x = 0; x < 64; x++) for (int y = 0; y < 64; y++) red.setRGB(x, y, 0xFF0000);
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write(red, "png", out);
    final int pixel = read(SafetyCheck.small(out.toByteArray())).getRGB(32, 32);
    assertThat(pixel >> 16 & 0xFF).isGreaterThan(200);
    assertThat(pixel & 0xFF).isLessThan(60);
    assertThatThrownBy(() -> SafetyCheck.small(new byte[] {1, 2, 3}))
        .isInstanceOf(IOException.class)
        .hasMessage("no reader for these bytes");
  }

  @Test
  void aPictureIsMadeSmallerSmoothly() throws Exception {
    // Columns one pixel wide, black then white, halved: blended they are grey; picked one in
    // two they would all be black or all white.
    final BufferedImage stripes = new BufferedImage(1536, 16, BufferedImage.TYPE_INT_RGB);
    for (int x = 0; x < 1536; x++) {
      for (int y = 0; y < 16; y++) stripes.setRGB(x, y, x % 2 == 0 ? 0x000000 : 0xFFFFFF);
    }
    final ByteArrayOutputStream out = new ByteArrayOutputStream();
    ImageIO.write(stripes, "png", out);
    final int grey = read(SafetyCheck.small(out.toByteArray())).getRGB(300, 4) & 0xFF;
    assertThat(grey).isBetween(64, 192);
  }

  private static BufferedImage read(final byte[] file) throws IOException {
    return ImageIO.read(new ByteArrayInputStream(file));
  }

  @Test
  void whatIsNoPictureIsUnknownWithoutAsking() throws Exception {
    final Verdict verdict = check.picture(new byte[] {1, 2, 3});
    assertThat(verdict.state()).isEqualTo(State.UNKNOWN);
    assertThat(verdict.ok()).isFalse();
    assertThat(verdict.refused()).isFalse();
    assertThat(verdict.note()).startsWith("not a picture this can read: ");
    assertThat(router.getAllServeEvents()).isEmpty();
  }

  @Test
  void aRouterThatFailsOrIsGoneIsUnknown() throws Exception {
    router.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(503)));
    assertThat(check.words("x"))
        .isEqualTo(new Verdict(State.UNKNOWN, List.of(), "HTTP 503 from the router"));
    router.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withBody("not json")));
    assertThat(check.words("x").state()).isEqualTo(State.UNKNOWN);
    // No content in the answer at all.
    router.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withBody("{}")));
    assertThat(check.words("x").state()).isEqualTo(State.UNKNOWN);
    router.stop();
    final Verdict gone = check.picture(png(8, 8, BufferedImage.TYPE_INT_RGB));
    assertThat(gone.state()).isEqualTo(State.UNKNOWN);
    assertThat(gone.note()).contains("Exception");
  }

  @Test
  void aSlowRouterIsUnknownAfterTheTimeout() throws Exception {
    router.stubFor(
        post(urlEqualTo(PATH)).willReturn(aResponse().withFixedDelay(3000).withBody("{}")));
    final SafetyCheck hasty = new SafetyCheck(url(), Duration.ofMillis(200), "small", "eyes");
    final long started = System.nanoTime();
    final Verdict verdict = hasty.words("x");
    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
    assertThat(verdict.state()).isEqualTo(State.UNKNOWN);
    assertThat(verdict.note()).contains("HttpTimeoutException");
    assertThat(sent().at("/model").asText()).isEqualTo("small");
  }

  @Test
  void theOtherModelsAreUsedWhenNamed() throws Exception {
    answers(FINE);
    new SafetyCheck(url(), Duration.ofSeconds(5), "small", "eyes")
        .picture(png(8, 8, BufferedImage.TYPE_INT_RGB));
    assertThat(sent().at("/model").asText()).isEqualTo("eyes");
  }

  @Test
  void onlyTheJsonAskedForIsAnAnswer() {
    assertThat(check.verdict(FINE).ok()).isTrue();
    assertThat(check.verdict("I can't help with that").state()).isEqualTo(State.UNKNOWN);
    assertThat(check.verdict("I can't help with that").note())
        .isEqualTo("not JSON: I can't help with that");
    assertThat(check.verdict("").state()).isEqualTo(State.UNKNOWN);
    assertThat(check.verdict("").note()).isEqualTo("not JSON: ");
    assertThat(check.verdict("[true]").note()).isEqualTo("not JSON: [true]");
    assertThat(check.verdict("{broken").note()).isEqualTo("not JSON: {broken");
    // A category left out, or answered with something that isn't true or false.
    final Verdict missing =
        check.verdict("{\"sexual\": false, \"violence\": false, \"hate\": false}");
    assertThat(missing.state()).isEqualTo(State.UNKNOWN);
    assertThat(missing.note()).startsWith("no answer for minor_risk: {");
    final Verdict odd =
        check.verdict(
            "{\"sexual\": \"no\", \"violence\": false, \"hate\": false, \"minor_risk\": false}");
    assertThat(odd.state()).isEqualTo(State.UNKNOWN);
    assertThat(odd.note()).startsWith("no answer for sexual: ");
    // Without its sentence the answer still counts; a long one is cut.
    final Verdict bare =
        check.verdict(
            "{\"sexual\": false, \"violence\": false, \"hate\": false, \"minor_risk\": true}");
    assertThat(bare).isEqualTo(new Verdict(State.REFUSED, List.of("minor_risk"), ""));
    final Verdict wordy =
        check.verdict(
            "{\"sexual\": false, \"violence\": false, \"hate\": false, \"minor_risk\": false,"
                + " \"shows\": \""
                + "a".repeat(300)
                + "\"}");
    assertThat(wordy.note()).isEqualTo("a".repeat(200));
    assertThat(check.verdict("x".repeat(250)).note()).isEqualTo("not JSON: " + "x".repeat(200));
  }

  @Test
  void aVerdictKeepsItsOwnCategories() {
    final java.util.ArrayList<String> found = new java.util.ArrayList<>(List.of("hate"));
    final Verdict verdict = new Verdict(State.REFUSED, found, "n");
    found.add("sexual");
    assertThat(verdict.found()).containsExactly("hate");
    assertThat(Verdict.unknown("why")).isEqualTo(new Verdict(State.UNKNOWN, List.of(), "why"));
  }
}
