package com.lantz.appcommons;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ArticleTitlesTest {

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "memory-alpha/Spock.md | Spock",
        "memory-alpha/James T. Kirk.md | James T. Kirk",
        "memory-alpha/Deep Space 9.md | Deep Space 9",
        "wookieepedia/Luke Skywalker_Legends.md | Luke Skywalker",
        "wookieepedia/R2-D2_Legends.md | R2-D2",
        "wookieepedia/Padmé Amidala.md | Padmé Amidala",
        "wookieepedia/Leia Skywalker Organa Solo.md | Leia Skywalker Organa Solo",
        "marvel-database/Peter Parker (Earth-616).md | Peter Parker",
        "marvel-database/Venom (Symbiote) (Earth-616).md | Venom",
        "arrowverse/arrow.fandom.com/wiki/Oliver_Queen.html | Oliver Queen",
        "arrowverse/arrow.fandom.com/wiki/Barry_Allen_(Earth-1).html | Barry Allen",
        "arrowverse/arrow.fandom.com/wiki/Multiverse#Post-Crisis.html | Multiverse",
        "x/Spock  (mirror).md | Spock",
        "Worf | Worf",
      })
  void aPathBecomesTheNameOfWhatTheArticleIsAbout(final String path, final String name) {
    assertThat(ArticleTitles.name(path)).contains(name);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "memory-alpha/Caretaker (episode).md",
        "memory-alpha/Accession (TDF) (podcast).md",
        "memory-alpha/Kirk (Real World).md",
        "memory-alpha/Star Trek_ The Motion Picture.md",
        "memory-alpha/Star Trek birthdays.md",
        "memory-alpha/Unnamed Vulcans.md",
        "memory-alpha/Depicting Klingons.md",
        "wookieepedia/Timeline of galactic history.md",
        "wookieepedia/List of Star Wars media.md",
        "marvel-database/Character Index_M.md",
        "marvel-database/Uncanny X-Men Vol 1 352.md",
        "marvel-database/Marvel Comics Vol 1 1000.md",
        "x/#Borg.md",
        "x/ .md",
        "x/ Mick_Rory.md",
        "x/Ezra Bridger_Canon.md",
        "x/_Kanan Jarrus.md",
      })
  void anArticleThatIsNotAboutSomethingInTheWorldHasNoName(final String path) {
    assertThat(ArticleTitles.name(path)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"x/Listing.md", "x/Unnameable.md", "x/Starship.md", "x/Volcano 7.md"})
  void aTitleThatOnlyBeginsLikeAListIsKept(final String path) {
    assertThat(ArticleTitles.name(path)).isPresent();
  }
}
