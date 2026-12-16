package com.lantz.appcommons;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What every app that has this library on its class path gets without asking: the {@link
 * HostCheck}, with the names in {@code cluster.web.hosts} (cluster.properties). Spring Boot finds
 * this class through {@code META-INF/spring/…AutoConfiguration.imports} and registers the filter.
 */
@Configuration(proxyBeanMethods = false)
public class WebGuards {

  /** Creates the configuration; Spring calls this. */
  public WebGuards() {}

  /**
   * The check on the {@code Host} header.
   *
   * @param hosts {@code cluster.web.hosts}: the names the cluster's apps answer to, with commas
   *     between; empty answers everything
   * @return the filter
   */
  @Bean
  public HostCheck hostCheck(@Value("${cluster.web.hosts:}") final String hosts) {
    return new HostCheck(List.of(hosts.split(",")));
  }
}
