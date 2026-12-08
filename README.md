# FuelPrice API

FuelPrice API is a Spring Boot REST API that powers the FuelPrice ecosystem. It provides services for vehicle management, fuel price tracking, refueling history, fuel consumption calculations, and location-based features.

The API is designed with scalability, maintainability, and clean architecture principles in mind, serving as the backend for the FuelPrice mobile application.

## Key Features

* **Vehicle Management:** Create, update, list, and manage vehicles.
* **Fuel Price Tracking:** Store and retrieve fuel prices for calculations and historical analysis.
* **Refueling History:** Register and track refueling events over time.
* **Fuel Consumption Analysis:** Calculate fuel efficiency and consumption metrics.
* **Location Services Integration:** Support geolocation-based features and nearby fuel station searches.
* **RESTful Architecture:** Standardized endpoints for seamless integration with mobile and web clients.
* **Authentication & Authorization:** Secure access to user resources.

## Technologies

* Java 21
* Spring Boot
* Spring Data JPA
* Spring Security
* Hibernate
* PostgreSQL
* Docker
* Maven
* JWT Authentication

## Architecture

This project follows Clean Architecture principles, promoting:

* Separation of concerns
* High maintainability
* Testability
* Scalability
* Domain-driven organization


## Preços de combustíveis (dados abertos da ANP) — POC FuelRadar

A API importa o **cadastro de revendedores** e a **pesquisa semanal de preços** da ANP para PostgreSQL + PostGIS e expõe consultas por município, raio, combustível e idade da observação. Detalhes em:

- [docs/ANP_DATA_SOURCE_ANALYSIS.md](docs/ANP_DATA_SOURCE_ANALYSIS.md): o que as fontes oficiais entregam de fato.
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) e [docs/DATABASE_MODEL.md](docs/DATABASE_MODEL.md).
- [docs/POC_VALIDATION_REPORT.md](docs/POC_VALIDATION_REPORT.md): resultados medidos e veredito.
- [docs/ROADMAP.md](docs/ROADMAP.md).

### Subir tudo

```bash
cp .env.example .env          # ajuste senhas e, se quiser, FUEL_IMPORT_API_KEY
docker compose up --build -d
```

- Na primeira subida, com o banco vazio e `FUEL_IMPORT_ON_STARTUP=true`, a API importa o cadastro nacional (10 requisições de 5.000 postos, com 2 s entre elas) e os dois arquivos semanais de preços.
- Acompanhe em `GET http://localhost:8080/api/v1/imports/status`.
- Swagger: http://localhost:8080/swagger-ui/index.html. Health: `/health` e `/actuator/health`.
- Variáveis em `.env.example`. Para importar só os municípios piloto: `FUEL_STATION_SCOPE=SP:AMERICANA,SP:SUMARE,SP:LIMEIRA,"SP:SANTA BARBARA D'OESTE",SP:NOVA ODESSA`.

### Reimportar / importar mais dados

Os endpoints POST exigem o cabeçalho `X-Import-Key` (quando `FUEL_IMPORT_API_KEY` está definida) ou uma chamada a partir da própria máquina do container:

```bash
K="X-Import-Key: $FUEL_IMPORT_API_KEY"
curl -XPOST -H "$K" localhost:8080/api/v1/imports/stations                      # cadastro (upsert por CNPJ)
curl -XPOST -H "$K" "localhost:8080/api/v1/imports/prices?dataset=weekly"       # últimas 4 semanas
curl -XPOST -H "$K" "localhost:8080/api/v1/imports/prices?dataset=semester:2026-01"  # histórico semestral (ZIP)
curl -XPOST -H "$K" -F file=@ca-2025-02.zip localhost:8080/api/v1/imports/prices/upload  # arquivo baixado manualmente
# sem chave configurada, de dentro do container:
docker compose exec app wget -qO- --post-data= "http://localhost:8080/api/v1/imports/prices?dataset=weekly"
```

As importações são idempotentes:

- Um arquivo idêntico (mesmo SHA-256) é marcado como `SKIPPED`.
- Linhas repetidas (mesmo posto, combustível e data) não duplicam.
- Coletas de datas novas viram histórico.
- O agendamento (`FUEL_SCHEDULE_ENABLED`) busca preços aos sábados e o cadastro no dia 1º de cada mês.

### Endpoints principais

```
GET /api/v1/fuels
GET /api/v1/cities?state=SP&q=amer
GET /api/v1/cities/summary?state=SP&city=Americana&fuel=gasoline&maxAgeDays=30
GET /api/v1/stations?state=SP&city=Americana&fuel=ethanol&hasPrice=true
GET /api/v1/stations/nearby?lat=-22.739&lon=-47.331&radiusKm=5&fuel=gasoline&sort=distance
GET /api/v1/stations/{id}            GET /api/v1/stations/{id}/prices?fuel=gasoline
GET /api/v1/prices?state=SP&city=Americana&fuel=gasoline&maxAgeDays=15&sort=price
GET /api/v1/prices/cheapest?city=Americana&state=SP&fuel=gasoline
GET /api/v1/prices/history?state=SP&city=Americana&fuel=gasoline
GET /api/v1/imports/status           GET /api/v1/imports/unmatched
```

- `fuel`: `gasoline`, `gasoline_additive`, `ethanol`, `diesel_s10`, `diesel_s500`, `cng` (aceita também `gasolina`, `etanol`, `gnv`).
- Todo preço retorna `collectedOn`, `ageDays`, `freshness` (`RECENT` até `FUEL_RECENT_DAYS` dias) e `source`.
- Distâncias são em linha reta (`distanceKind: STRAIGHT_LINE`).

### Testes

```bash
mvn test                                              # unitários + integração (Testcontainers PostGIS; requer Docker)
mvn test -Dgroups=external -Dtest.excludedGroups=     # chama os servidores reais da ANP
```

> JDK 23+: o `pom.xml` define `<proc>full</proc>` para o Lombok continuar funcionando.

## Getting Started

### Prerequisites

* Java 21+
* Maven 3.9+
* Docker (optional)
* PostgreSQL

### Running Locally

```bash
mvn spring-boot:run
```

### Running Tests

```bash
mvn test
```

### Build

```bash
mvn clean package
```

## Docker

Docker support is available for local development and deployment.

```bash
docker compose up --build -d
```

## Related Projects

* FuelPrice App (Flutter Mobile Application)
* FuelPrice API (Spring Boot Backend)
