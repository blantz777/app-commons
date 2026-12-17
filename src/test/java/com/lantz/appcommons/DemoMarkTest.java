package com.lantz.appcommons;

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
