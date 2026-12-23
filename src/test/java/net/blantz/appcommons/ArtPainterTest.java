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
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import net.blantz.appcommons.ArtPainter.Picture;
import net.blantz.appcommons.testing.TestNet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ArtPainterTest {

  private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G'};

  private WireMockServer router;
  private ArtPainter art;

  @BeforeEach
  void setUp() {
    router = new WireMockServer(options().bindAddress(TestNet.LOOPBACK).dynamicPort());
    router.start();
    art = painter(Duration.ofSeconds(5));
  }

  private ArtPainter painter(final Duration timeout) {
    return new ArtPainter(
        "http://" + TestNet.LOOPBACK + ":" + router.port() + "/v1/images/art", timeout);
  }

  @AfterEach
  void tearDown() {
    router.stop();
  }

  @Test
  void aPictureFromWordsIsAskedForAndThePngAnswered() throws Exception {
    router.stubFor(post("/v1/images/art").willReturn(aResponse().withStatus(200).withBody(PNG)));

    assertThat(art.paint(Picture.of("slide", "a lake", 1280, 720))).isEqualTo(PNG);

    // Exactly these fields: no seed and no image unless asked for.
    router.verify(
        postRequestedFor(urlEqualTo("/v1/images/art"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withRequestBody(
                equalToJson(
                    "{\"kind\":\"slide\",\"prompt\":\"a lake\",\"width\":1280,\"height\":720}"))
            .withoutHeader("Upgrade"));
  }

  @Test
  void aSeedAndAPictureToPaintFromAreSentWhenGiven() throws Exception {
    router.stubFor(post("/v1/images/art").willReturn(aResponse().withStatus(200).withBody(PNG)));
    final byte[] photo = {'A', 'B', 'C'};
    final Picture picture = Picture.of("poster", "a western poster", 320, 480).from(photo).seed(0);
    // The picture keeps its own copy of the photo.
    photo[0] = 'Z';

    art.paint(picture);
    art.paint(Picture.of("slide", "a farm", 64, 48).seed(7));

    router.verify(
        postRequestedFor(urlEqualTo("/v1/images/art"))
            .withRequestBody(
                equalToJson(
                    "{\"kind\":\"poster\",\"prompt\":\"a western poster\",\"width\":320,"
                        + "\"height\":480,\"seed\":0,\"image\":\"QUJD\"}")));
    router.verify(
        postRequestedFor(urlEqualTo("/v1/images/art"))
            .withRequestBody(
                equalToJson(
                    "{\"kind\":\"slide\",\"prompt\":\"a farm\",\"width\":64,\"height\":48,"
                        + "\"seed\":7}")));
  }

  @Test
  void aRefusalIsAnError() {
    router.stubFor(post("/v1/images/art").willReturn(aResponse().withStatus(503)));
    assertThatThrownBy(() -> art.paint(Picture.of("slide", "x", 16, 16)))
        .isInstanceOf(IOException.class)
        .hasMessage("art error: HTTP 503 from the router");
  }

  @Test
  void noPictureIsAnError() {
    router.stubFor(post("/v1/images/art").willReturn(aResponse().withStatus(200)));
    assertThatThrownBy(() -> art.paint(Picture.of("slide", "x", 16, 16)))
        .isInstanceOf(IOException.class)
        .hasMessage("art error: no picture");
  }

  @Test
  void aRouterSlowerThanTheTimeoutIsAnError() {
    router.stubFor(
        post("/v1/images/art")
            .willReturn(aResponse().withStatus(200).withBody(PNG).withFixedDelay(3000)));
    assertThatThrownBy(
            () -> painter(Duration.ofMillis(300)).paint(Picture.of("slide", "x", 16, 16)))
        .isInstanceOf(HttpTimeoutException.class);
  }
}
