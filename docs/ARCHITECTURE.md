# Arquitetura (POC FuelRadar dentro do FuelPrice)

## Decisão de stack

A especificação original pedia ASP.NET Core + Angular. O projeto já existia em **Spring Boot 4.1 (Java 21) + Flutter**, com PostgreSQL e Docker. A POC foi construída na stack existente:

- Mesmas capacidades: Flyway em vez de EF Migrations, JdbcTemplate + PostGIS em vez de EF + NetTopologySuite, commons-csv em vez de CsvHelper, springdoc em vez de Swashbuckle, `@Scheduled` em vez de `BackgroundService`.
- O app Flutter já tinha mapa (flutter_map + OpenStreetMap), geolocalização e a calculadora etanol × gasolina, que agora consomem a API.

## Visão geral

```
                    ANP (público)
   revendedoresapi.anp.gov.br        gov.br/anp .../shpc/*.csv|zip
              │  JSON paginado                │  CSV ; UTF-8/Latin-1
              ▼                               ▼
┌──────────────────────── FuelPriceApi (monólito) ─────────────────────────┐
│ fuel.anp        AnpHttp (timeout, 3 tentativas, 2 s entre requisições)    │
│                 AnpRevendedoresClient, AnpPriceCsvReader (streaming)       │
│ fuel.importing  StationImportService  (Processo A: upsert por CNPJ)        │
│                 PriceImportService    (Processo B: hash, lote 1000, unnest) │
│                 UnmatchedPriceResolver, ImportCoordinator (1 por vez)      │
│                 ImportScheduling (carga inicial + cron semanal/mensal)     │
│ fuel.query      FuelQueryRepository (SQL + ST_DWithin/ST_Distance)         │
│ fuel.web        /api/v1/... , /api/v1/imports/... (X-Import-Key)          │
│ (existente)     users, auth, health                                        │
└──────────────┬────────────────────────────────────────────────────────────┘
               │ JDBC                          ▲ HTTP JSON
               ▼                               │
     PostgreSQL 16 + PostGIS 3.5        App Flutter (aba "Postos")
     volume postgres_data               mapa, lista, detalhe, painel,
     volume anp_data (arquivos brutos)  calculadoras
```

## Decisões

| Decisão | Motivo |
|---|---|
| Monólito com pacote `com.fuelpriceapi.fuel` separado em `anp`, `importing`, `query`, `web` e `domain` | Separação clara sem a cerimônia de módulos Maven ou camadas Application/Infrastructure separadas, desnecessárias numa POC |
| SQL explícito (JdbcTemplate) nas tabelas novas, JPA mantido só em `users` | Upserts em lote com `ON CONFLICT`, `unnest` e funções PostGIS ficam legíveis em SQL. Evita hibernate-spatial |
| Flyway (`V1__users`, `V2__fuel_prices`) e `ddl-auto=none` | Schema versionado. `baseline-on-migrate` aceita bancos criados antes pelo `ddl-auto=update` |
| Coordenadas como `geography(Point,4326)` + índice GiST | `ST_DWithin` em metros, sem projeção |
| Importação assíncrona com uma única thread | HTTP responde 202. Duas importações nunca disputam as mesmas tabelas |
| Arquivo bruto salvo em `data/raw` + SHA-256 | Auditoria e reprocessamento. O hash evita reimportar o mesmo arquivo |
| Idempotência por linha: `UNIQUE (gas_station_id, fuel_type_id, collected_on)` | Arquivos semanais se sobrepõem (4 semanas). Uma nova data nunca sobrescreve outra |
| Preço sem cadastro vai para `unmatched_price` | Nada é descartado em silêncio. É resolvido automaticamente após cada importação de cadastro |
| POST de importação: `X-Import-Key` ou, sem chave configurada, só a partir de loopback | Proteção suficiente para a POC sem autenticação de usuário |
| CORS só para GET em `/api/**` | Necessário para o Flutter web. Apps nativos não usam CORS |
| Distância sempre rotulada `STRAIGHT_LINE` | Não é distância rodoviária |

## Atualidade dos dados

- `fuel.freshness.recent-days` (padrão 10, env `FUEL_RECENT_DAYS`): até esse limite a observação é `RECENT`; depois, `STALE`.
- `fuel.freshness.default-max-age-days` (padrão 45): idade máxima padrão nas listagens. Pode ser alterada por requisição com `maxAgeDays`.
- A idade é calculada em dias corridos, no fuso America/Sao_Paulo, a partir da data da coleta.
- A pesquisa é semanal e o arquivo sai alguns dias depois, por isso 10 dias cobre a semana mais recente publicada.

## Fluxos

**Processo A (cadastro):** páginas da API → `StationRecord.from` (normaliza CNPJ, separa logradouro e número, valida coordenada) → upsert em lote com `WHERE ... IS DISTINCT FROM`, que só atualiza o que mudou → estatísticas → `UnmatchedPriceResolver.resolve()`.

**Processo B (preços):** download (só de prefixos permitidos) → `data/raw/prices/<timestamp>-<arquivo>` → SHA-256 (arquivo idêntico vira `SKIPPED`) → abre o CSV ou o CSV dentro do ZIP → leitura em streaming → blocos de 1.000 linhas → busca os IDs dos postos por CNPJ → `INSERT ... SELECT FROM unnest(...) ON CONFLICT DO UPDATE WHERE price <>` com `RETURNING (xmax = 0)` para contar inseridos e atualizados → o que não tem cadastro vai para `unmatched_price`.
