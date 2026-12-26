# sofia-supermarkets-api

[![build](https://github.com/StefanBratanov/sofia-supermarkets-api/actions/workflows/build.yml/badge.svg)](https://github.com/StefanBratanov/sofia-supermarkets-api/actions/workflows/build.yml)
[![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=StefanBratanov_sofia-supermarkets-api&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=StefanBratanov_sofia-supermarkets-api)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=StefanBratanov_sofia-supermarkets-api&metric=coverage)](https://sonarcloud.io/component_measures?id=StefanBratanov_sofia-supermarkets-api&metric=coverage)

API за извличане на информация за продукти от супермаркети в София.

[![Swagger UI](https://validator.swagger.io/validator?url=https://api.naoferta.net/v3/api-docs)](https://api.naoferta.net/swagger-ui.html)

## Сайтове, използващи това API

- [Алкохол на оферта](https://naoferta.net/)
- [Евтино днес](https://stefanbratanov.github.io/evtino-dnes/) – сравнение на цените на
  всекидневните продукти (сирене, месо, плодове, ориз, боб...) в магазините в София

## Поддържани супермаркети

- [x] Billa

> Получава информация за продуктите от https://ssbbilla.site/. Изображенията се извличат въз основа
> на
> първия резултат в търсенето на изображения в Google

- [x] Fantastico

> Изтегля PDF брошурите от https://www.fantastico.bg/special-offers и анализира информацията за
> продуктите в тях. Изображенията се извличат въз основа на първия резултат в търсенето на
> изображения
> в Google.

- [x] Kaufland

> Получава информация за продуктите от https://www.kaufland.bg/.

- [x] Lidl

> Получава информация за продуктите от https://www.lidl.bg/.

- [x] T-Market

> Получава информация за продуктите от категориите с напитки на https://tmarketonline.bg/.

- [x] ProMarket

> Не е в данните на КЗП, но всеки ден публикува цените си в същия формат (чл. 55б от Закона за
> въвеждане на еврото) на https://promarket.bg/дневни-цени/. Те са част от официалните цени по-долу.

## Оферти от сайтовете и брошурите (`/v2/offers`)

Всеки час приложението обхожда сайтовете и брошурите на веригите по-горе и записва намерените
продукти в базата данни, така че са налични веднага след рестарт. Всеки продукт получава група и
категория: `alcohol` с `beer`, `wine`, `rakia`, `vodka`, `whiskey` и `other`, или `food` с
`cheese`, `dairy`, `meat`, `deli`, `fish`, `eggs`, `fruit`, `vegetables`, `grains`, `pantry`,
`canned` и `bakery` (сладкиши, напитки, готови храни и нехранителни стоки остават без група), а
очевидните грешки от разчитането на брошурите (празно име, невъзможна цена, отстъпка от 75% и
повече) се пропускат. Продуктите от група `alcohol` без снимка получават снимка от търсене на
изображения, качена в CDN. Идентификаторите на веригите са същите като в `/v2/chains`.

| Endpoint | Описание |
|---|---|
| `GET /v2/offers?chain=&group=&category=&q=&discounted=&sort=name\|price\|discount&page=&size=` | Продукти и оферти (до 1000 на страница) |

Например всички намалени алкохолни напитки, с най-голямата отстъпка първо:
`/v2/offers?group=alcohol&discounted=true&sort=discount&size=1000`.

Това е заявката, която използва https://naoferta.net/. Старите endpoints (`/products`,
`/products/alcohol` и `/products/flat/alcohol`) са премахнати.

## Официални цени (КЗП)

Всеки ден приложението изтегля отворените данни на Комисията за защита на потребителите от
https://kolkostruva.bg/opendata (чл. 68п от ЗЗП). Те съдържат цените от „голямата потребителска
кошница“ (101 групи стоки) на големите търговци. Пазят се само магазините в София (ЕКАТТЕ 68134),
обобщени по продукт: най-ниска, медианна и най-висока цена, най-ниска промоционална цена и
магазинът с най-ниска цена. Историята пази само дните, в които цената се е променила (90 дни).

Вериги с официални цени: Billa, Fantastico, Kaufland, Lidl, T-Market, Minimart, ДАР, КОМЕ (CBA),
CBA, Аванти, Hit Max, METRO, KAM, eBag, dm и Lilly. Към тях е добавен ProMarket, който не е в данните
на КЗП, от собствения му дневен файл с цени.

| Endpoint | Описание |
|---|---|
| `GET /v2/chains` | Веригите и датата, за която са цените |
| `GET /v2/categories` | Групите стоки от кошницата |
| `GET /v2/stores?chain=` | Магазините в София |
| `GET /v2/products?chain=&category=&q=&promo=&sort=name\|price&page=&size=` | Продукти с цени |
| `GET /v2/products/{id}` | Един продукт |
| `GET /v2/products/{id}/history` | Промените в цената на продукта |

Източник: КЗП, kolkostruva.bg. Задължението за публикуване е до 9 август 2027 г., затова
източникът е допълнителен и може да се изключи с `kzp.enabled=false`.

Проучване на липсващите вериги и план за развитие:
[docs/sofia-coverage-roadmap.html](docs/sofia-coverage-roadmap.html).

## Tech Stack

* Kotlin
* Gradle
* Spring Boot

## Code Style

Kotlin code conventions, based on [ktfmt](https://github.com/facebook/ktfmt)
and [google-java-format](https://github.com/google/google-java-format) are used in this project. To
reformat code, run:

```
./gradlew spotlessApply
```

## Running Locally

Install JDK 21 or above from [here](https://jdk.java.net/).

* **Unix**

```
./gradlew bootRun
```

* **Windows**

```
gradlew.bat bootRun
```

The following environment variables need to be set prior to running:

* DB_URL
* DB_USERNAME
* DB_PASSWORD
* GOOGLE_API_KEY
* CLOUDINARY_API_SECRET

A database in memory is enough, for example:

```
-DDB_URL="jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1" -DDB_USERNAME=sa -DDB_PASSWORD=
```

The tables (offers, КЗП prices, image URLs) are created on startup from
`src/main/resources/schema.sql`.

Navigate to <http://localhost:8080/swagger-ui.html> to check the API documentation and
test the endpoints.

![API Documentation](images/swagger-ui.png)
