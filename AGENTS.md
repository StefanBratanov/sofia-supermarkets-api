# AGENTS.md

Notes for coding agents working on this repository. The README (in Bulgarian) describes the
product; this file is about how to change it safely.

## What this is

A Kotlin / Spring Boot API with grocery offers and prices from supermarkets in Sofia, Bulgaria.
Its consumers are two frontends, both calling it through a Cloudflare worker (`proxy/`) that
caches responses for 1 hour:

- https://naoferta.net (repository `../na-oferta`), which only calls
  `GET /v2/offers?group=alcohol&discounted=true&size=1000` (see `src/components/api.js` there).
- Евтино днес, https://stefanbratanov.github.io/evtino-dnes/ (repository `../evtino-dnes`), which
  compares everyday groceries: `/v2/categories`, `/v2/chains`, `/v2/products` and
  `/v2/offers?group=food` (see `src/api.js` there).

Do not change the shape of these endpoints without updating both frontends in the same change.
All endpoints are under `/v2`; the v1 `/products...` endpoints were removed.

There are two kinds of data:

- **Scraped offers** (`flows/`, `extractors/`, `links/`, `brochure/`, `pdf/`, `offers/`):
  Billa, Fantastico, Kaufland, Lidl and T-Market. Flows run hourly (`flows.runner.cron`) and once
  in the background after startup (`Main`), so the app is ready at once and serves the offers
  stored before the restart. Each flow leaves its products in an in-memory map
  (`ProductStoreRepository`); then `OfferUpdater` replaces that chain's rows in the
  `scraped_offer` table for `GET /v2/offers`. It classifies them (`AlcoholClassifier`, then
  `FoodClassifier` for everyday groceries), drops duplicates and parsing errors, keeps earlier
  pictures and searches missing ones for the groups in `offers.images.groups` (every 10 minutes
  too).
- **Official prices** (`kzp/`, `/v2/...`): the daily open-data ZIP that large retailers report to
  the КЗП (kolkostruva.bg/opendata). `KzpImporter` checks hourly, streams the ZIP, keeps only
  Sofia rows (EKATTE 68134) and stores one summary row per chain product. ProMarket is not in
  that ZIP but publishes the same rows daily; `ProMarketImporter` reads the CSV linked from its
  "Дневни цени" page and saves it as one more chain (`saveSeparateChain`). See
  `docs/sofia-coverage-roadmap.html` for the research and roadmap.

## Production constraints (important)

- Runs on a 1 GB Oracle VM with `-Xmx512m` and 1 GB swap. No headless browser (Chrome/Selenium
  was removed because it froze the VM). Use plain HTTP and HTML / JSON / PDF parsing.
- The production database is **H2 in a file**
  (`jdbc:h2:file:/home/ubuntu/sofia-supermarkets-api/data/sofia`). It used to be in memory, so
  the code still keeps tables small: aggregate rather than store per-store or per-day rows, and
  stream large inputs instead of loading them.
- `spring.jpa.hibernate.ddl-auto` is `none`, and Spring creates JPA tables only for in-memory
  databases. Every table, JPA ones included (`product_image`), must be in
  `src/main/resources/schema.sql`, which runs on every start: use `CREATE TABLE IF NOT EXISTS` and
  SQL that works on both H2 and PostgreSQL (no `ON CONFLICT`, no `MERGE`). A missing table makes
  startup fail.
- Use the shared Jsoup session in `common/CommonUtils.kt` (`executeHtml`, `getHtmlDocument`) for
  scraping. New clients per request used to exhaust the VM's thread limit.
- Image search (`image/GoogleImageSearch.kt`) is rate limited: Brave searches run in the
  background, 30 s apart, and back off for an hour after HTTP 429.

## Build and test

```
./gradlew spotlessApply      # ktfmt (Google style); CI fails on formatting
./gradlew build              # compile, tests, jar
./gradlew test --tests '*KzpImportTest'
```

- JDK 21. Tests run on H2 with the `test` profile settings in `src/test/resources`.
- Tests must not need the internet. Serve fixtures with `TestHttpServer` (a local HTTP server in
  the test sources) and point the code at its URL. Tests that hit real sites are `@Disabled`.
- CI (`.github/workflows/build.yml`) runs SonarCloud. The quality gate needs **80% coverage on
  new code**, counting branches, so add tests with every change.
- Dependencies are locked in `gradle.lockfile`. After changing a dependency run
  `./gradlew dependencies --write-locks`. Third-party GitHub Actions are pinned to commit SHAs.

## Layout

| Path | Contents |
|---|---|
| `api/` | OpenAPI and CORS configuration |
| `offers/` | `/v2/offers`: classifier, updater, repository, controller |
| `kzp/` | КЗП open data: parser, importer, repository, `/v2` controller |
| `flows/` | One flow per scraped chain, wired in `FlowsConfig` |
| `extractors/`, `links/`, `brochure/`, `pdf/` | Scrapers and PDF parsing |
| `image/` | Product image search and the Cloudinary CDN |
| `scheduled/` | Scheduled jobs |
| `proxy/` | Cloudflare worker in front of the API |
| `docs/` | Research and roadmap |

## Working agreements

- Commit on the checked-out branch (usually `master`) when asked; the owner pushes.
- Do not commit logs (`application.log`) or secrets. Secrets come from environment variables
  (`GOOGLE_API_KEY`, `CLOUDINARY_API_SECRET`, `DB_*`, `SONAR_TOKEN` in CI).
- Credit КЗП / kolkostruva.bg as the source of the official prices.
