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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The library of articles the puzzle and quiz apps draw on: one Qdrant collection (REST), each
 * article a {@code path} of one {@code source}, cut into chunks. Asks which articles a source has
 * and how they start.
 */
public class Library {

  /** Chunks share about this many characters with the one before; looked for when joining. */
  static final int MAX_OVERLAP = 400;

  private final String url;
  private final String apiKey;
  private final String collection;
  private final Duration timeout;
  private final ObjectMapper mapper = new ObjectMapper();
  private final HttpClient http;

  /**
   * @param url Qdrant's REST address
   * @param apiKey its API key; blank sends none
   * @param collection the collection, or an alias of it
   * @param timeout how long one request may take
   */
  public Library(
      final String url, final String apiKey, final String collection, final Duration timeout) {
    this.url = url;
    this.apiKey = apiKey;
    this.collection = collection;
    this.timeout = timeout;
    this.http =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();
  }

  /**
   * A source's biggest articles: the {@code path}s with the most chunks, biggest first.
   *
   * @param source the {@code source} payload value
   * @param limit how many at most
   * @return the paths
   * @throws IOException if Qdrant refused, failed or took too long
   * @throws InterruptedException if interrupted while waiting
   */
  public List<String> biggestArticles(final String source, final int limit)
      throws IOException, InterruptedException {
    final ObjectNode body = mapper.createObjectNode().put("key", "path").put("limit", limit);
    body.putObject("filter").putArray("must").add(match("source", "value", source));
    final List<String> paths = new ArrayList<>();
    for (final JsonNode hit : post("/facet", body).path("hits")) {
      paths.add(hit.path("value").asText());
    }
    return paths;
  }

  /**
   * How articles start.
   *
   * @param paths the articles, each by its path in the collection
   * @return each found article's first chunk of text, by its path
   * @throws IOException if Qdrant refused, failed or took too long
   * @throws InterruptedException if interrupted while waiting
   */
  public Map<String, String> firstChunks(final List<String> paths)
      throws IOException, InterruptedException {
    if (paths.isEmpty()) return Map.of();
    final ObjectNode body = mapper.createObjectNode().put("limit", paths.size());
    body.put("with_vector", false).putArray("with_payload").add("path").add("text_segment");
    final ArrayNode any = mapper.createArrayNode();
    paths.forEach(any::add);
    body.putObject("filter")
        .putArray("must")
        .add(match("path", "any", any))
        .add(match("chunk_index", "value", 0));
    final Map<String, String> chunks = new HashMap<>();
    for (final JsonNode point : post("/points/scroll", body).path("points")) {
      final JsonNode payload = point.path("payload");
      chunks.put(payload.path("path").asText(), payload.path("text_segment").asText());
    }
    return Map.copyOf(chunks);
  }

  /**
   * The articles that stay once those about the real world are left out.
   *
   * @param paths the articles, each by its path in the collection
   * @param markers text that says an article is about a real person or a work ("birthday:",
   *     "Directed by")
   * @return the paths, in the same order, whose first chunk has none of the markers; all of them,
   *     without asking, when there are no markers
   * @throws IOException if Qdrant refused, failed or took too long
   * @throws InterruptedException if interrupted while waiting
   */
  public List<String> without(final List<String> paths, final List<String> markers)
      throws IOException, InterruptedException {
    if (markers.isEmpty()) return List.copyOf(paths);
    final Map<String, String> starts = firstChunks(paths);
    return paths.stream()
        .filter(path -> markers.stream().noneMatch(starts.getOrDefault(path, "")::contains))
        .toList();
  }

  /**
   * The start of one article: its first chunks put back together, the text two chunks share kept
   * once.
   *
   * @param path the article's path in the collection
   * @param chunks how many chunks from its start
   * @return the text; empty when the article isn't there
   * @throws IOException if Qdrant refused, failed or took too long
   * @throws InterruptedException if interrupted while waiting
   */
  public String opening(final String path, final int chunks)
      throws IOException, InterruptedException {
    final ObjectNode body = mapper.createObjectNode().put("limit", chunks);
    body.put("with_vector", false).putArray("with_payload").add("chunk_index").add("text_segment");
    final ObjectNode below = mapper.createObjectNode().put("key", "chunk_index");
    below.putObject("range").put("lt", chunks);
    body.putObject("filter").putArray("must").add(match("path", "value", path)).add(below);
    final Map<Integer, String> byIndex = new TreeMap<>();
    for (final JsonNode point : post("/points/scroll", body).path("points")) {
      final JsonNode payload = point.path("payload");
      byIndex.put(payload.path("chunk_index").asInt(), payload.path("text_segment").asText());
    }
    final StringBuilder text = new StringBuilder();
    for (final String chunk : byIndex.values()) {
      text.append(chunk, overlap(text, chunk), chunk.length());
    }
    return text.toString();
  }

  /** How many characters at the start of {@code next} are already the end of {@code text}. */
  static int overlap(final CharSequence text, final String next) {
    final String end = text.toString();
    int n = Math.min(MAX_OVERLAP, Math.min(end.length(), next.length()));
    // Every text ends with the empty start, so this stops at 0 at the latest.
    while (!end.endsWith(next.substring(0, n))) n--;
    return n;
  }

  /** A filter condition: the payload key matches this value ("value") or one of these ("any"). */
  private ObjectNode match(final String key, final String how, final Object wanted) {
    final ObjectNode condition = mapper.createObjectNode().put("key", key);
    condition.putObject("match").set(how, mapper.valueToTree(wanted));
    return condition;
  }

  private JsonNode post(final String path, final ObjectNode body)
      throws IOException, InterruptedException {
    final HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(url + "/collections/" + collection + path))
            .timeout(timeout)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
    if (!apiKey.isBlank()) request.header("api-key", apiKey);
    final HttpResponse<String> res =
        http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    if (res.statusCode() != 200) {
      throw new IOException("Qdrant error: HTTP " + res.statusCode());
    }
    return mapper.readTree(res.body()).path("result");
  }
}
