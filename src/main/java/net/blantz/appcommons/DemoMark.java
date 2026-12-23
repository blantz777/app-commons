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

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Whether a request came through the demo address. The small apps are open to the outside for
 * demonstrations only: the reverse proxy passes {@code /demo/<app>/} on to the same app as the
 * plain address, adding {@value #HEADER}, and a visitor from outside may make something only with
 * that mark. The proxy removes the header from every request it receives, so a visitor can't send
 * it themselves.
 */
public final class DemoMark {

  /** The header the reverse proxy adds on the demo address. */
  public static final String HEADER = "X-Demo";

  private DemoMark() {}

  /**
   * Whether a request came through the demo address.
   *
   * @param request the request
   * @return true if it carries {@value #HEADER}
   */
  public static boolean marked(final HttpServletRequest request) {
    final String mark = request.getHeader(HEADER);
    return mark != null && !mark.isBlank();
  }

  /**
   * Whether the current request came through the demo address.
   *
   * @return true if it did; false outside a request
   */
  public static boolean current() {
    return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes web
        && marked(web.getRequest());
  }
}
