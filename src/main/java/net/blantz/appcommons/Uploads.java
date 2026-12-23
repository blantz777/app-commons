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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** Checks on a file a visitor sent, made before anything is decoded. */
public final class Uploads {

  private Uploads() {}

  /**
   * Whether Java can read the bytes as a picture, by their type; nothing is decoded.
   *
   * @param bytes the file
   * @return true if there is a reader for it
   * @throws IOException if the bytes can't be looked at
   */
  public static boolean picture(final byte[] bytes) throws IOException {
    try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
      return ImageIO.getImageReaders(in).hasNext();
    }
  }

  /**
   * How many pixels a picture says it has (width times height), read from its header alone. A small
   * file can declare a picture that needs gigabytes to decode, so check this against a limit before
   * decoding.
   *
   * @param bytes the file
   * @return the pixels; 0 if it is no picture or its header can't be read
   */
  public static long pixels(final byte[] bytes) {
    try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
      final Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) return 0;
      final ImageReader reader = readers.next();
      try {
        reader.setInput(in, true, true);
        return (long) reader.getWidth(0) * reader.getHeight(0);
      } finally {
        reader.dispose();
      }
    } catch (IOException | RuntimeException e) {
      return 0;
    }
  }
}
