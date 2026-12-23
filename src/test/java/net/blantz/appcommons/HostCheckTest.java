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

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class HostCheckTest {

  private static MockHttpServletResponse ask(final HostCheck check, final String host)
      throws Exception {
    final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/x");
    // As the container does it: the server's name is the Host header's, without the port.
    request.setServerName(host == null ? "" : HostCheck.name(host));
    final MockHttpServletResponse response = new MockHttpServletResponse();
    final MockFilterChain chain = new MockFilterChain();
    check.doFilter(request, response, chain);
    // Passed on means the chain saw the request.
    response.setHeader("X-Passed", String.valueOf(chain.getRequest() != null));
    return response;
  }

  @Test
  void theHostIsTheNameWithoutItsPort() {
    assertThat(HostCheck.name("Example.NET:8080")).isEqualTo("example.net");
    assertThat(HostCheck.name(" example.net ")).isEqualTo("example.net");
    assertThat(HostCheck.name("10.0.0.7:80")).isEqualTo("10.0.0.7");
    assertThat(HostCheck.name("[::1]:8080")).isEqualTo("[::1]");
    assertThat(HostCheck.name("[::1]")).isEqualTo("[::1]");
    assertThat(HostCheck.name("[::1")).isEqualTo("[::1");
    assertThat(HostCheck.name(":8080")).isEqualTo(":8080");
    assertThat(HostCheck.name("")).isEmpty();
    assertThat(HostCheck.name(null)).isEmpty();
  }

  @Test
  void aRequestForOneOfTheAppsNamesIsPassedOn() throws Exception {
    final HostCheck check = new HostCheck(List.of(" App.example.net ", "localhost", "", "[::1]"));
    for (final String host :
        List.of("app.example.net", "APP.example.net:8094", "localhost:8094", "[::1]:8094")) {
      final MockHttpServletResponse response = ask(check, host);
      assertThat(response.getStatus()).as(host).isEqualTo(200);
      assertThat(response.getHeader("X-Passed")).as(host).isEqualTo("true");
    }
    assertThat(check.allows("app.example.net")).isTrue();
    assertThat(check.allows("evil.example")).isFalse();
  }

  @Test
  void aRequestForAnotherHostIsRefusedBeforeAnythingSeesIt() throws Exception {
    final HostCheck check = new HostCheck(List.of("app.example.net"));
    for (final String host : new String[] {"evil.example", "app.example.net.evil.example", null}) {
      final MockHttpServletResponse response = ask(check, host);
      assertThat(response.getStatus()).as(String.valueOf(host)).isEqualTo(421);
      assertThat(response.getHeader("X-Passed")).isEqualTo("false");
      assertThat(response.getContentType()).isEqualTo("text/plain;charset=UTF-8");
      assertThat(response.getContentAsString())
          .isEqualTo("This app does not answer to that host name.");
    }
    assertThat(HostCheck.REFUSED).isEqualTo(421);
    assertThat(check.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE);
  }

  @Test
  void aRequestSentByAnotherSitesPageIsRefused() throws Exception {
    final HostCheck check = new HostCheck(List.of("app.example.net", "[::1]"));
    assertThat(check.allowsOrigin(null)).isTrue();
    assertThat(check.allowsOrigin("https://app.example.net")).isTrue();
    assertThat(check.allowsOrigin("http://APP.example.net:8094")).isTrue();
    assertThat(check.allowsOrigin("http://[::1]:8094")).isTrue();
    assertThat(check.allowsOrigin("https://evil.example")).isFalse();
    assertThat(check.allowsOrigin("null")).isFalse();
    assertThat(check.allowsOrigin("://app.example.net")).isFalse();
    assertThat(check.allowsOrigin("app.example.net")).isFalse();
    assertThat(new HostCheck(List.of()).allowsOrigin("https://evil.example")).isTrue();

    final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/x");
    request.setServerName("app.example.net");
    request.addHeader("Origin", "https://evil.example");
    final MockHttpServletResponse response = new MockHttpServletResponse();
    final MockFilterChain chain = new MockFilterChain();
    check.doFilter(request, response, chain);
    assertThat(response.getStatus()).isEqualTo(421);
    assertThat(chain.getRequest()).isNull();

    final MockHttpServletRequest own = new MockHttpServletRequest("POST", "/api/x");
    own.setServerName("app.example.net");
    own.addHeader("Origin", "https://app.example.net");
    final MockFilterChain passed = new MockFilterChain();
    check.doFilter(own, new MockHttpServletResponse(), passed);
    assertThat(passed.getRequest()).isNotNull();
  }

  @Test
  void withNoNamesEverythingIsAnswered() throws Exception {
    final HostCheck open = new HostCheck(List.of("", " "));
    assertThat(ask(open, "anything.example").getStatus()).isEqualTo(200);
    assertThat(ask(open, null).getHeader("X-Passed")).isEqualTo("true");
  }

  @Test
  void anAppGetsTheCheckFromTheClustersSetting() {
    try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
      context
          .getEnvironment()
          .getPropertySources()
          .addFirst(
              new MapPropertySource(
                  "test",
                  java.util.Map.of(
                      "cluster.web.hosts",
                      "a.example, B.example",
                      "cluster.web.trusted",
                      "192.0.2.76, 192.0.2.77")));
      context.register(WebGuards.class);
      context.refresh();
      final HostCheck check = context.getBean(HostCheck.class);
      assertThat(check.allows("b.example:8080")).isTrue();
      assertThat(check.allows("c.example")).isFalse();
      // The owner's other machines reach HomeNetwork the same way.
      assertThat(HomeNetwork.local("192.0.2.76")).isTrue();
      assertThat(HomeNetwork.local("192.0.2.77")).isTrue();
    }
    // Without the setting: no names, everything answered.
    try (AnnotationConfigApplicationContext context =
        new AnnotationConfigApplicationContext(WebGuards.class)) {
      assertThat(context.getBean(HostCheck.class).allows("c.example")).isTrue();
      // And nobody else's machine counts as this one.
      assertThat(HomeNetwork.local("192.0.2.76")).isFalse();
    }
    assertThat(
            getClass()
                .getResource(
                    "/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"))
        .isNotNull();
  }
}
