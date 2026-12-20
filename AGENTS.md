# AGENTS.md

Notes for coding agents working on this repository. The README (in Bulgarian) describes the
product; this file is about how to change it safely.

## What this is

A Kotlin / Spring Boot API with grocery offers and prices from supermarkets in Sofia, Bulgaria.
Its main consumer is the frontend https://naoferta.net (repository `../na-oferta`), which only
calls `GET /products/flat/alcohol?offers=true` through a Cloudflare worker (`proxy/`) that caches
responses for 1 hour. Do not change the shape of the `/products/...` endpoints without updating
`../na-oferta` in the same change.

There are two kinds of data:

- **Scraped offers** (`flows/`, `extractors/`, `links/`, `brochure/`, `pdf/`): Billa, Fantastico,
  Kaufland, Lidl and T-Market. Flows run hourly (`flows.runner.cron`) and once at startup (the
  `Main` `CommandLineRunner`, so readiness and `/actuator/health` stay `OUT_OF_SERVICE` until the
  first run ends). Results live in an in-memory key-value map (`ProductStoreRepository`), which
  the v1 endpoints read. After each flow, `OfferUpdater` copies that chain's products into the
  `scraped_offer` table for `GET /v2/offers`: it classifies them (`AlcoholClassifier`, shared
  with v1), drops parsing errors, keeps earlier pictures and searches missing ones for the groups
  in `offers.images.groups` (every 10 minutes too). v1 gets the same pictures from the image cache,
  because both search by "name quantity". The plan is to move `../na-oferta` to `/v2/offers` and
  then remove v1.
- **Official prices** (`kzp/`, `/v2/...`): the daily open-data ZIP that large retailers report to
  the КЗП (kolkostruva.bg/opendata). `KzpImporter` checks hourly, streams the ZIP, keeps only
  Sofia rows (EKATTE 68134) and stores one summary row per chain product. See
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
| `api/` | v1 controllers (`/products`, `/products/alcohol`, `/products/flat/alcohol`) |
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
