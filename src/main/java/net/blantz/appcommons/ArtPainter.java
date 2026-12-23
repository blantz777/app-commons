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
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import org.jspecify.annotations.Nullable;

/**
 * Has the router paint a picture: {@code POST /v1/images/art} with what to paint, answered with the
 * PNG once it is made. The art server behind the router paints one picture at a time, so a picture
 * may wait for the ones asked for before it; the timeout covers that wait too.
 */
public class ArtPainter {

  /** What to paint. Made with {@link #of}, then {@link #seed} and {@link #from} as needed. */
  public static final class Picture {
    private final String kind;
    private final String prompt;
    private final int width;
    private final int height;
    private final @Nullable Integer seed;
    private final byte @Nullable [] image;

    private Picture(
        final String kind,
        final String prompt,
        final int width,
        final int height,
        final @Nullable Integer seed,
        final byte @Nullable [] image) {
      this.kind = kind;
      this.prompt = prompt;
      this.width = width;
      this.height = height;
      this.seed = seed;
      this.image = image;
    }

    /**
     * A picture from words alone.
     *
     * @param kind the router's kind of picture, which decides the model ({@code slide}, {@code
     *     cover}, {@code poster})
     * @param prompt what it shows
     * @param width its width in pixels, a multiple of 16
     * @param height its height in pixels
     * @return the picture to ask for
     */
    public static Picture of(
        final String kind, final String prompt, final int width, final int height) {
      return new Picture(kind, prompt, width, height, null, null);
    }

    /**
     * The same picture with the painter's seed set, so asking again paints the same.
     *
     * @param value the seed
     * @return the picture to ask for
     */
    public Picture seed(final int value) {
      return new Picture(kind, prompt, width, height, value, image);
    }

    /**
     * The same picture painted from another: a photo's people, or a scene to change.
     *
     * @param file the other picture's file bytes
     * @return the picture to ask for
     */
    public Picture from(final byte[] file) {
      return new Picture(kind, prompt, width, height, seed, file.clone());
    }
  }

  private final URI url;
  private final Duration timeout;
  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http =
      HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .connectTimeout(Duration.ofSeconds(5))
          .build();

  /**
   * Creates the painter.
   *
   * @param url the router's art endpoint
   * @param timeout how long one picture may take, waiting in the router's line included
   */
  public ArtPainter(final String url, final Duration timeout) {
    this.url = URI.create(url);
    this.timeout = timeout;
  }

  /**
   * Paints a picture.
   *
   * @param picture what to paint
   * @return the PNG file's bytes
   * @throws IOException if the router refused, failed, took too long or answered no picture
   * @throws InterruptedException if interrupted while waiting
   */
  public byte[] paint(final Picture picture) throws IOException, InterruptedException {
    final ObjectNode body =
        mapper
            .createObjectNode()
            .put("kind", picture.kind)
            .put("prompt", picture.prompt)
            .put("width", picture.width)
            .put("height", picture.height);
    if (picture.seed != null) body.put("seed", picture.seed);
    if (picture.image != null) {
      body.put("image", Base64.getEncoder().encodeToString(picture.image));
    }
    final HttpResponse<byte[]> res =
        http.send(
            HttpRequest.newBuilder(url)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build(),
            HttpResponse.BodyHandlers.ofByteArray());
    if (res.statusCode() != 200) {
      throw new IOException("art error: HTTP " + res.statusCode() + " from the router");
    }
    if (res.body().length == 0) throw new IOException("art error: no picture");
    return res.body();
  }
}
