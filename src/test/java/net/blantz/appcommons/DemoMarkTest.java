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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class DemoMarkTest {

  @AfterEach
  void clear() {
    RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void aRequestThroughTheDemoAddressCarriesTheProxysMark() {
    final MockHttpServletRequest plain = new MockHttpServletRequest();
    assertThat(DemoMark.marked(plain)).isFalse();
    final MockHttpServletRequest blank = new MockHttpServletRequest();
    blank.addHeader(DemoMark.HEADER, " ");
    assertThat(DemoMark.marked(blank)).isFalse();
    final MockHttpServletRequest demo = new MockHttpServletRequest();
    demo.addHeader(DemoMark.HEADER, "1");
    assertThat(DemoMark.marked(demo)).isTrue();

    assertThat(DemoMark.current()).isFalse();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(plain));
    assertThat(DemoMark.current()).isFalse();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(demo));
    assertThat(DemoMark.current()).isTrue();
  }
}
