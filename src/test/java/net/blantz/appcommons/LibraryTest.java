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
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import net.blantz.appcommons.testing.TestNet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LibraryTest {

  private static final String FACET = "/collections/documents/facet";
  private static final String SCROLL = "/collections/documents/points/scroll";

  private WireMockServer server;
  private String url;

  @BeforeEach
  void setUp() {
    server = new WireMockServer(options().bindAddress(TestNet.LOOPBACK).dynamicPort());
    server.start();
    url = "http://" + TestNet.LOOPBACK + ":" + server.port();
  }

  @AfterEach
  void tearDown() {
    server.stop();
  }

  @Test
  void asksForASourcesBiggestArticles() throws Exception {
    server.stubFor(
        post(FACET)
            .willReturn(
                okJson(
                    "{\"result\":{\"hits\":[{\"value\":\"memory-alpha/Spock.md\",\"count\":152},"
                        + "{\"value\":\"memory-alpha/Worf.md\",\"count\":144}]},\"status\":\"ok\"}")));

    assertThat(library("s3cret").biggestArticles("memory-alpha", 2))
        .containsExactly("memory-alpha/Spock.md", "memory-alpha/Worf.md");

    server.verify(
        postRequestedFor(urlEqualTo(FACET))
            .withHeader("api-key", equalTo("s3cret"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withRequestBody(
                equalToJson(
                    "{\"key\":\"path\",\"limit\":2,\"filter\":{\"must\":["
                        + "{\"key\":\"source\",\"match\":{\"value\":\"memory-alpha\"}}]}}")));
  }

  @Test
  void asksHowArticlesStart() throws Exception {
    server.stubFor(
        post(SCROLL)
            .willReturn(
                okJson(
                    "{\"result\":{\"points\":[{\"id\":\"a\",\"payload\":{\"path\":\"m/Spock.md\","
                        + "\"text_segment\":\"# Spock\"}}]}}")));

    assertThat(library(" ").firstChunks(List.of("m/Spock.md", "m/Worf.md")))
        .isEqualTo(Map.of("m/Spock.md", "# Spock"));

    server.verify(
        postRequestedFor(urlEqualTo(SCROLL))
            .withoutHeader("api-key")
            .withRequestBody(
                equalToJson(
                    "{\"limit\":2,\"with_vector\":false,\"with_payload\":[\"path\",\"text_segment\"],"
                        + "\"filter\":{\"must\":["
                        + "{\"key\":\"path\",\"match\":{\"any\":[\"m/Spock.md\",\"m/Worf.md\"]}},"
                        + "{\"key\":\"chunk_index\",\"match\":{\"value\":0}}]}}")));
  }

  @Test
  void noArticlesAreNotAskedAbout() throws Exception {
    assertThat(library("").firstChunks(List.of())).isEmpty();
    assertThat(server.getAllServeEvents()).isEmpty();
  }

  @Test
  void aRefusalIsAnError() {
    server.stubFor(post(FACET).willReturn(aResponse().withStatus(403)));
    assertThatThrownBy(() -> library("").biggestArticles("x", 1))
        .isInstanceOf(IOException.class)
        .hasMessage("Qdrant error: HTTP 403");
  }

  @Test
  void anAnswerSlowerThanTheTimeoutIsAnError() {
    server.stubFor(post(FACET).willReturn(okJson("{}").withFixedDelay(4000)));
    assertThatThrownBy(() -> library("").biggestArticles("x", 1)).isInstanceOf(IOException.class);
  }

  @Test
  void anArticlesOpeningIsItsFirstChunksJoinedWithTheSharedTextOnce() throws Exception {
    // Out of order, and each chunk starts with the end of the one before.
    server.stubFor(
        post(SCROLL)
            .willReturn(
                okJson(
                    "{\"result\":{\"points\":["
                        + "{\"payload\":{\"chunk_index\":2,\"text_segment\":\"officer. He wed Dax.\"}},"
                        + "{\"payload\":{\"chunk_index\":0,\"text_segment\":\"Worf is a Klingon\"}},"
                        + "{\"payload\":{\"chunk_index\":1,\"text_segment\":\"a Klingon and an officer.\"}}"
                        + "]}}")));

    assertThat(library("").opening("m/Worf.md", 3))
        .isEqualTo("Worf is a Klingon and an officer. He wed Dax.");

    server.verify(
        postRequestedFor(urlEqualTo(SCROLL))
            .withRequestBody(
                equalToJson(
                    "{\"limit\":3,\"with_vector\":false,"
                        + "\"with_payload\":[\"chunk_index\",\"text_segment\"],"
                        + "\"filter\":{\"must\":["
                        + "{\"key\":\"path\",\"match\":{\"value\":\"m/Worf.md\"}},"
                        + "{\"key\":\"chunk_index\",\"range\":{\"lt\":3}}]}}")));
  }

  @Test
  void anArticleThatIsNotThereHasNoOpening() throws Exception {
    server.stubFor(post(SCROLL).willReturn(okJson("{\"result\":{\"points\":[]}}")));
    assertThat(library("").opening("m/Nobody.md", 4)).isEmpty();
  }

  @Test
  void theSharedTextIsTheLongestEndThatStartsTheNextChunk() {
    assertThat(Library.overlap("abcabc", "abcabcd")).isEqualTo(6);
    assertThat(Library.overlap("xabc", "abcd")).isEqualTo(3);
    assertThat(Library.overlap("abc", "xyz")).isZero();
    assertThat(Library.overlap("", "abc")).isZero();
    assertThat(Library.overlap("abc", "")).isZero();
    // The whole of a short next chunk, and the whole of a short text.
    assertThat(Library.overlap("xxabc", "abc")).isEqualTo(3);
    assertThat(Library.overlap("abc", "abcxx")).isEqualTo(3);
    // No more than MAX_OVERLAP characters are looked at.
    final String same = "a".repeat(Library.MAX_OVERLAP + 50);
    assertThat(Library.overlap(same, same)).isEqualTo(Library.MAX_OVERLAP);
  }

  @Test
  void articlesAboutTheRealWorldAreLeftOut() throws Exception {
    server.stubFor(
        post(SCROLL)
            .willReturn(
                okJson(
                    "{\"result\":{\"points\":["
                        + "{\"payload\":{\"path\":\"m/Berman.md\",\"text_segment\":\"birthday: 1945\"}},"
                        + "{\"payload\":{\"path\":\"m/Spock.md\",\"text_segment\":\"species: Vulcan\"}},"
                        + "{\"payload\":{\"path\":\"m/Pilot.md\",\"text_segment\":\"Directed by X\"}}"
                        + "]}}")));

    // Worf's first chunk wasn't found: nothing says he is from the real world.
    assertThat(
            library("")
                .without(
                    List.of("m/Worf.md", "m/Berman.md", "m/Spock.md", "m/Pilot.md"),
                    List.of("birthday:", "Directed by")))
        .containsExactly("m/Worf.md", "m/Spock.md");
  }

  @Test
  void withoutMarkersEveryArticleStaysAndNothingIsAsked() throws Exception {
    assertThat(library("").without(List.of("m/b.md", "m/a.md"), List.of()))
        .containsExactly("m/b.md", "m/a.md");
    assertThat(server.getAllServeEvents()).isEmpty();
  }

  private Library library(final String key) {
    return new Library(url, key, "documents", Duration.ofSeconds(2));
  }
}
