package com.lantz.appcommons;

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
