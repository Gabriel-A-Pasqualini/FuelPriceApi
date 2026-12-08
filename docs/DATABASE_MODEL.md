# Modelo de dados

Migrations em `src/main/resources/db/migration`. PostgreSQL 16 + PostGIS 3.5.

```
import_batch 1──* gas_station (import_batch_id: último lote que alterou o posto)
import_batch 1──* fuel_price
import_batch 1──* unmatched_price
gas_station  1──* fuel_price  *──1 fuel_type
gas_station  1──* unmatched_price (resolved_station_id, após resolução)
```

## gas_station
| Coluna | Tipo | Observação |
|---|---|---|
| id | bigserial | |
| cnpj | char(14) UNIQUE | Só dígitos, zeros à esquerda preservados. Chave natural |
| legal_name | text | razaoSocial |
| trade_name | text | Nulo: a ANP não fornece |
| brand | text | distribuidora |
| street, address_number, complement, neighborhood | text | `endereco` separado na última vírgula |
| city, state | text, char(2) | Maiúsculas sem acento (como a ANP) |
| postal_code | varchar(8) | |
| location | geography(Point,4326) | Nulo quando não há coordenada válida. Índice GiST |
| location_validation, location_accuracy, location_obtained_on, location_source | | Metadados de qualidade da ANP |
| registration_status | text | situacaoConstatada (código bruto) |
| anp_authorization, anp_simp_code | text | |
| registered_products | text[] | Produtos do cadastro |
| data_source | varchar | `ANP_REVENDEDORES_API` |
| created_at, updated_at | timestamptz (UTC) | |

## fuel_type
Tabela fixa (seed na V2). `code` é usado na API.

| id | code | anp_product_name | unidade |
|---|---|---|---|
| 1 | gasoline | GASOLINA | R$/L |
| 2 | gasoline_additive | GASOLINA ADITIVADA | R$/L |
| 3 | ethanol | ETANOL | R$/L |
| 4 | diesel_s10 | DIESEL S10 | R$/L |
| 5 | diesel_s500 | DIESEL | R$/L |
| 6 | cng | GNV | R$/m³ |

## fuel_price
Uma observação por posto, combustível e data de coleta. **Histórico preservado**: datas novas geram linhas novas. Uma correção para a mesma data atualiza a linha (contada como `records_updated`).

| Coluna | Tipo |
|---|---|
| gas_station_id, fuel_type_id | FK |
| price | numeric(10,3) > 0 |
| unit_of_measure | text (como no arquivo) |
| collected_on | date: data original da coleta, sem fuso |
| imported_at | timestamptz (UTC) |
| source | `ANP_PRICE_CSV` |
| import_batch_id | FK |

`UNIQUE (gas_station_id, fuel_type_id, collected_on)`. Índice `(fuel_type_id, gas_station_id, collected_on DESC)` para "último preço por posto".

## unmatched_price
Linhas do CSV cujo CNPJ não existe em `gas_station`. Guarda os dados brutos do arquivo (nome da revenda, endereço, município). `UNIQUE (cnpj, fuel_type_id, collected_on)`. `resolved_at` e `resolved_station_id` são preenchidos quando o cadastro passa a conter o CNPJ; a observação então é copiada para `fuel_price`. Pendências: `GET /api/v1/imports/unmatched`.

## import_batch
`source`, `source_url`, `file_name`, `file_hash` (SHA-256), `raw_file_path`, `started_at`, `finished_at`, `status` (RUNNING, SUCCEEDED, FAILED, SKIPPED) e contadores:

- `records_read`: linhas lidas.
- `records_imported`: novas.
- `records_updated`: alteradas.
- `records_ignored`: já existentes e iguais, produto não acompanhado ou duplicadas no mesmo bloco.
- `records_failed`: inválidas, com amostra em `error_message`.
- `records_unmatched`: sem cadastro.
