# app-commons

`net.blantz:app-commons` — what the small public apps (Music Maker, Poster Maker, Spot the
Difference, Word Search, Trivia Quiz, Bible) share, so they stop copying each other (cluster-build#49). Plain
Java 27; Jackson and SLF4J come with it, the servlet API and Spring Web are the app's own
(`compileOnly` here: every app is a Spring MVC app). A new app builds on this, not on a copy of
another app.

| Type | What it is |
|---|---|
| `Makers` | Who made each creation, with no sign-in: the browser's key (`X-Maker-Key`) is kept hashed in `<dir>/<id>.json` beside the name to show (`X-Maker-Name`). `claim`, `may` (its maker or the owner), `own` (its maker only), `admin`, `keyed`, `by`, `forget`, and `past` (what a maker gives up to stay within their limit). `Makers.Visitor` is who sent the current request |
| `HomeNetwork` | `direct(request)`: the owner's request, sent from the machine the app runs on (no `X-Forwarded-For`, and the sender's address is loopback or one of this machine's own); another machine on the home network is a visitor (cluster-build#44), unless its address is in `cluster.web.trusted` (`trust(addresses)`, which `WebGuards` calls at start; cluster-build#69). `local(address)`; `address(request)`: the address the proxy added (the last one), for limits |
| `HostCheck` | A filter every app with this library gets by itself (`WebGuards`, an auto-configuration): a request whose `Host` is not one of `cluster.web.hosts` (cluster.properties), or whose `Origin` is another site, gets 421. Stops a page elsewhere from reaching an app through a name of its own (DNS rebinding). No names set: everything answered |
| `AddressLimiter` | So many times per address in a stretch of time, in memory. `allow(address)` |
| `GuardedFetcher` | Downloads a link someone untrusted named (a visitor, or a model the router fetches for), to a file (`fetch`) or to memory (`bytes`, or `get` with the final address and Content-Type): `http(s)` to public addresses only, every redirect checked (3 at most, `withHops`), a size limit and a timeout. The address check is the HTTP client's own name lookup (Apache HttpClient's `DnsResolver`), so the address checked is the address connected to and DNS rebinding has no second lookup (Ai-router#42); `internal` also refuses carrier NAT, the reserved IPv4 ranges and IPv6 that carries an IPv4 address (NAT64, 6to4, Teredo). `withOpen` names links fetched without the check (the router's listed LAN pages); `GuardedFetcher.Refused` carries a sentence for the page, a `reason` and an HTTP `status` |
| `ArtPainter` | The router's `POST /v1/images/art`: `paint(Picture.of(kind, prompt, width, height))`, with `.seed(n)` and `.from(bytes)` when needed; answers the PNG |
| `Retention` | How long an outside creation is kept: safe for a while, then it gives way when room is needed (`spare`), and past the longest it goes (`over`); what something still holds (a gift page) is kept. `Makers.outside(id)` says which were made from outside |
| `DemoMark` | Whether a request came through the demo address: the reverse proxy adds `X-Demo` there and removes it everywhere else |
| `DailyBudget` | How many things are made in a day by everyone it is asked for, counted in a small file so a restart doesn't hand out the day again |
| `ProofOfWork` | A moment of work a browser does before it makes something: a signed challenge, good once and for a few minutes, answered with a number whose SHA-256 with it starts with so many zero bits (`X-Proof`) |
| `SafetyCheck` | Whether words (`words(...)`) or a picture (`picture(bytes)`) fit a public family page (cluster-build#51): asked of the router's `/v1/chat/completions` with a fixed rubric and a JSON schema, the words of model `fast`, the picture (a copy at most 768 pixels long) of `vision`. Categories `sexual`, `violence`, `hate`, `minor_risk`. A `Verdict` is `OK`, `REFUSED` (with what was found and the model's note) or `UNKNOWN` (no answer, a wrong answer, the router down), which a caller treats as a refusal. The visitor's words are fenced as data, so an instruction typed among them changes nothing. `SafetyCheckLiveTest` (run with `SAFETY_LIVE_URL`) tries the real models |
| `Reports` | The creations someone reported: `report(id, address, reason)` hides one at once (a file per id, so it stays hidden over a restart), `hidden(id)`, `all()`, `clear(id)` |
| `MakerRecords` | Who made what, kept for the owner and shown on no page: one JSON line per creation (id, time, address, the maker's hashed key, what it is), `find(id)`, `prune()` drops lines older than the days it keeps |
| `Uploads` | Checks before decoding: `picture(bytes)` (is there a reader for it) and `pixels(bytes)` (width × height from the header alone) |
| `Words` | `clean(text, max)`: one trimmed line, cut to a length |
| `Library` | The articles the puzzle and quiz apps draw on, read from Qdrant over REST: `biggestArticles(source, limit)` (the paths with the most chunks), `firstChunks(paths)` and `opening(path, chunks)` (an article's first chunks joined, the shared text once) |
| `ArticleTitles` | `name(path)`: what an article is about ("Peter Parker" for `marvel-database/Peter Parker (Earth-616).md`), or nothing for a list, a work (an episode, a film, an issue of a comic) or a subpage |

Test helpers come as test fixtures (`net.blantz.appcommons.testing`): `TestNet.LOOPBACK` (bind
WireMock to 127.0.0.1) and `DirectExecutorService` (jobs run on the calling thread).

```groovy
implementation 'net.blantz:app-commons:1.0.0-SNAPSHOT'
testImplementation testFixtures('net.blantz:app-commons:1.0.0-SNAPSHOT')
```

An app makes its own beans from these with its own settings (see `Shared` in Music Maker and
Poster Maker) and keeps what is its own: the kinds and sizes of its pictures stay in its `ArtClient`.

Not here yet: the pages' shared JavaScript (`escHtml`, the maker key) and the apps' `deploy.sh`.

## Build

```bash
./gradlew check                # Spotless, PMD 7.29.0, tests, JaCoCo LINE+BRANCH >= 95%
```

PMD uses a copy of the apps' ruleset (build-logic's `blantz-pmd-ruleset.xml`), since this is the
apps' code. Inside `cluster-build` the apps use this source directly; a lone clone of an app takes
the snapshot from the Forgejo Maven registry.

## Licence

This library is licensed under the GNU Lesser General Public License, version 3 or later (LGPL-3.0-or-later). See [COPYING.LESSER](COPYING.LESSER), which adds to the GNU General Public License in [COPYING](COPYING).
