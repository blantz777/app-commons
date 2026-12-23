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

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What every app that has this library on its class path gets without asking: the {@link
 * HostCheck}, with the names in {@code cluster.web.hosts}, and the owner's other machines from
 * {@code cluster.web.trusted} given to {@link HomeNetwork} (cluster.properties). Spring Boot finds
 * this class through {@code META-INF/spring/…AutoConfiguration.imports} and registers the filter.
 */
@Configuration(proxyBeanMethods = false)
public class WebGuards {

  /** Creates the configuration; Spring calls this. */
  public WebGuards() {}

  /**
   * The check on the {@code Host} header. Making it also tells {@link HomeNetwork} which other
   * machines count as this one, so that is settled before the first request.
   *
   * @param hosts {@code cluster.web.hosts}: the names the cluster's apps answer to, with commas
   *     between; empty answers everything
   * @param trusted {@code cluster.web.trusted}: the addresses of other machines whose requests
   *     count as this machine's own, with commas between; empty for none
   * @return the filter
   */
  @Bean
  public HostCheck hostCheck(
      @Value("${cluster.web.hosts:}") final String hosts,
      @Value("${cluster.web.trusted:}") final String trusted) {
    HomeNetwork.trust(List.of(trusted.split(",")));
    return new HostCheck(List.of(hosts.split(",")));
  }
}
