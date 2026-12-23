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
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Who made each creation (a song, a poster), so that only its maker can change or delete it.
 *
 * <p>There is no sign-in. A browser makes itself a random key, keeps it, and sends it with every
 * request ({@value #KEY_HEADER}); what it creates is stamped with the key's hash, in a small file
 * of its own ({@code <makers-dir>/<id>.json}), beside the name the visitor gave ({@value
 * #NAME_HEADER}). Everyone sees and plays everything. A request from the machine the app runs on
 * ({@link HomeNetwork#direct}) is the owner's and may change anything, including what was made
 * before there were makers.
 *
 * <p>An app makes one of these as a bean, with its own folder and limit.
 */
public class Makers {

  /** The header carrying the browser's own key. */
  public static final String KEY_HEADER = "X-Maker-Key";

  /** The header carrying the name shown beside what the visitor makes, URL-encoded. */
  public static final String NAME_HEADER = "X-Maker-Name";

  /** The longest name shown. */
  public static final int NAME_MAX = 40;

  private static final Logger log = LoggerFactory.getLogger(Makers.class);
  private static final Pattern ID = Pattern.compile("[0-9a-f-]{36}");
  private static final Pattern KEY = Pattern.compile("[0-9A-Za-z-]{16,100}");

  /**
   * Whoever sent the current request.
   *
   * @param key the browser's key, or empty
   * @param name the name to show, or empty
   * @param admin whether the request is the owner's: it came from this machine itself
   */
  public record Visitor(String key, String name, boolean admin) {

    /**
     * The current request's visitor; nobody outside a request.
     *
     * @return who is asking
     */
    public static Visitor current() {
      if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes web)) {
        return new Visitor("", "", false);
      }
      return of(web.getRequest());
    }

    /**
     * A request's visitor.
     *
     * @param request the request
     * @return who sent it
     */
    public static Visitor of(final HttpServletRequest request) {
      final String key = Optional.ofNullable(request.getHeader(KEY_HEADER)).orElse("");
      return new Visitor(
          KEY.matcher(key).matches() ? key : "",
          name(request.getHeader(NAME_HEADER)),
          HomeNetwork.direct(request));
    }

    private static String name(final @Nullable String header) {
      if (header == null) return "";
      try {
        return Words.clean(URLDecoder.decode(header, StandardCharsets.UTF_8), NAME_MAX);
      } catch (IllegalArgumentException e) {
        return "";
      }
    }
  }

  /**
   * What is kept for a creation: its maker's hashed key, the name to show, and whether it was made
   * from outside the home network (a file written before that was kept says no).
   */
  record Maker(String owner, String by, boolean outside) {}

  private final Path dir;
  private final int most;
  private final Supplier<Visitor> visitor;
  private final BooleanSupplier outsider;
  private final ObjectMapper mapper = new ObjectMapper();

  /**
   * Creates the makers.
   *
   * @param dir where the makers' files are kept
   * @param most how many creations one maker keeps
   */
  public Makers(final Path dir, final int most) {
    this(dir, most, Visitor::current, Makers::proxied);
  }

  /**
   * Creates the makers with a visitor of the caller's choosing, for tests.
   *
   * @param dir where the makers' files are kept
   * @param most how many creations one maker keeps
   * @param visitor who is asking now
   */
  public Makers(final Path dir, final int most, final Supplier<Visitor> visitor) {
    // In a test with two kinds of visitor, whoever isn't the owner is from outside.
    this(dir, most, visitor, () -> !visitor.get().admin());
  }

  /**
   * Creates the makers with a visitor and a way in of the caller's choosing, for tests.
   *
   * @param dir where the makers' files are kept
   * @param most how many creations one maker keeps
   * @param visitor who is asking now
   * @param outsider whether they ask from outside the home network
   */
  public Makers(
      final Path dir,
      final int most,
      final Supplier<Visitor> visitor,
      final BooleanSupplier outsider) {
    this.dir = dir;
    this.most = most;
    this.visitor = visitor;
    this.outsider = outsider;
  }

  /** Whether the current request came through the reverse proxy; false outside a request. */
  static boolean proxied() {
    return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes web
        && HomeNetwork.proxied(web.getRequest());
  }

  /**
   * Stamps a new creation with the current visitor. A visitor without a key leaves it without a
   * maker.
   *
   * @param id the creation's id
   */
  public void claim(final String id) {
    final Visitor v = visitor.get();
    if (v.key().isEmpty() || !ID.matcher(id).matches()) return;
    try {
      Files.createDirectories(dir);
      Files.write(
          file(id),
          mapper.writeValueAsBytes(new Maker(hash(v.key()), v.name(), outsider.getAsBoolean())));
    } catch (IOException e) {
      log.warn("Makers: can't keep the maker of {} -- {}", id, e.toString());
    }
  }

  /**
   * Whether the current visitor may rename or delete a creation: its maker, or the owner.
   *
   * @param id the creation's id
   * @return true if they may
   */
  public boolean may(final String id) {
    final Visitor v = visitor.get();
    return v.admin() || own(id);
  }

  /**
   * Whether a creation is the current visitor's own. Unlike {@link #may}, the owner owns nothing by
   * being the owner.
   *
   * @param id the creation's id
   * @return true if the visitor's key made it
   */
  public boolean own(final String id) {
    final Visitor v = visitor.get();
    return !v.key().isEmpty() && find(id).filter(m -> m.owner().equals(hash(v.key()))).isPresent();
  }

  /**
   * Whether the current request is the owner's: it came from this machine itself.
   *
   * @return true if it did
   */
  public boolean admin() {
    return visitor.get().admin();
  }

  /**
   * Whether the current visitor sent a key. Without one nothing they make has a maker, and no limit
   * per maker can hold them.
   *
   * @return true if they did
   */
  public boolean keyed() {
    return !visitor.get().key().isEmpty();
  }

  /**
   * The hash of the browser key a creation was made with, for the owner's record of who made what
   * ({@link MakerRecords}); never shown to a visitor.
   *
   * @param id the creation's id
   * @return the hash, or empty for a creation nobody claimed
   */
  public String keyOf(final String id) {
    return find(id).map(Maker::owner).orElse("");
  }

  /**
   * The name shown beside a creation.
   *
   * @param id the creation's id
   * @return the name its maker gave, or empty
   */
  public String by(final String id) {
    return find(id).map(Maker::by).orElse("");
  }

  /**
   * Whether the current visitor asks from outside the home network: through the reverse proxy.
   * Anyone at home is not, the owner's machine or another; what is open to the outside only for
   * demonstrations (a day's share, how long things are kept) is held to them alone.
   *
   * @return true if they do
   */
  public boolean visiting() {
    return outsider.getAsBoolean();
  }

  /**
   * Whether a creation was made by a visitor from outside the home network. One without a maker
   * (made at home without a key, or before there were makers) was not.
   *
   * @param id the creation's id
   * @return true if it was
   */
  public boolean outside(final String id) {
    return find(id).filter(Maker::outside).isPresent();
  }

  /**
   * Forgets a deleted creation's maker.
   *
   * @param id the creation's id
   */
  public void forget(final String id) {
    if (!ID.matcher(id).matches()) return;
    try {
      Files.deleteIfExists(file(id));
    } catch (IOException e) {
      log.warn("Makers: can't forget the maker of {} -- {}", id, e.toString());
    }
  }

  /**
   * What the current visitor has to give up to make one more: of the kept creations, their own past
   * the newest {@code most - 1}.
   *
   * @param kept the ids of what is kept, newest first
   * @return the ids to drop, oldest last; none for a visitor without a key
   */
  public List<String> past(final List<String> kept) {
    final Visitor v = visitor.get();
    if (v.key().isEmpty()) return List.of();
    final String owner = hash(v.key());
    final List<String> own =
        kept.stream()
            .filter(id -> find(id).filter(m -> m.owner().equals(owner)).isPresent())
            .toList();
    return own.subList(Math.min(Math.max(most - 1, 0), own.size()), own.size());
  }

  private Optional<Maker> find(final String id) {
    if (!ID.matcher(id).matches()) return Optional.empty();
    try {
      return Optional.of(mapper.readValue(Files.readAllBytes(file(id)), Maker.class));
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  private Path file(final String id) {
    return dir.resolve(id + ".json");
  }

  /**
   * The key as it is kept: its SHA-256, so the files never hold a key someone could reuse.
   *
   * @param key a browser's key
   * @return its hash in hex
   */
  public static String hash(final String key) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
