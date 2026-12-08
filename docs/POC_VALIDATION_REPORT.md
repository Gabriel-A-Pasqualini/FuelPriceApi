# Relatório de validação da POC (FuelRadar no FuelPrice)

- **Execução:** 07/12/2026, 21:22–21:36 (horário de Brasília) = 08/12/2026 00:22–00:36 UTC. Investigação das fontes em 02/12/2026.
- **Ambiente:** Docker Compose local (PostGIS 16-3.5 + API Spring Boot 4.1 / Java 21), Linux.
- **Branch:** `feature/anp-fuel-prices` (FuelPriceApi) e `feature/anp-precos-postos` (FuelPrice).

Todos os números abaixo vêm de execuções reais contra os servidores da ANP. Nada foi simulado.

## 1. Fontes oficiais efetivamente utilizadas

| Fonte | URL testada | Resultado |
|---|---|---|
| Cadastro de revendedores | `https://revendedoresapi.anp.gov.br/v1/combustivel?numeropagina=1..10` | OK. **Fora do ar** às 00:22 UTC (ConnectException e HTTP 522 do Cloudflare); voltou às 00:28 |
| Cadastro (filtro) | `...?uf=SP&municipio=AMERICANA` (e as outras 4 cidades piloto) | OK |
| Swagger | `https://revendedoresapi.anp.gov.br/swagger/v1/swagger.json` | OK |
| Preços, 4 semanas | `https://www.gov.br/anp/pt-br/centrais-de-conteudo/dados-abertos/arquivos/shpc/qus/ultimas-4-semanas-gasolina-etanol.csv` | OK (7,97 MB) |
| Preços, 4 semanas | `.../shpc/qus/ultimas-4-semanas-diesel-gnv.csv` | OK (3,57 MB) |
| Preços, semestre | `.../shpc/dsas/ca/ca-2026-01.zip` | OK (8,26 MB, CSV de 72 MB) |
| Preços, 2021 (Latin-1) | `.../shpc/dsas/ca/ca-2021-02.csv` (primeiros bytes) | OK, vira fixture de teste |

## 2. Resultados da importação

| Indicador | Valor |
|---|---|
| Postos importados (Brasil) | **45.868** |
| Postos com coordenadas | **39.219 (85,5%)**, todas marcadas pela ANP como "não validada" |
| Postos de Americana/SP | **58** (48 com coordenadas, 10 só na listagem) |
| Postos com algum preço | 7.769 (5.796 apenas com o arquivo de 4 semanas) |
| Observações de preço armazenadas | **471.844** (01/01/2026 a 04/12/2026) |
| Associação preço ↔ cadastro, arquivo semanal | 66.236 / 67.561 = **98,0%** |
| Associação preço ↔ cadastro, semestre 2026-01 | 405.608 / 422.412 = **96,0%** |
| Observações sem cadastro (pendentes, não descartadas) | 18.129 linhas de 443 CNPJs (`GET /api/v1/imports/unmatched`) |
| Linhas inválidas | 0 em 489.973 linhas lidas |
| Preço mais recente (Brasil) | coleta de **04/12/2026** (3 dias antes da execução) |
| Preço mais recente (Americana) | coleta de **24/11/2026** (13 dias: classificado `STALE`, com o limite de 10 dias) |
| Banco após a carga | 180 MB (`fuel_price` 96 MB). Memória: API 480 MB, banco 174 MB |

### Municípios piloto (últimos 45 dias)

| Município | Cadastrados | Com coordenada | Com preço recente | Última coleta |
|---|---|---|---|---|
| Americana | 58 | 48 | 14 | 24/11/2026 |
| Sumaré | 47 | 41 | 15 | 18/11/2026 |
| Limeira | 58 | 54 | 28 | 30/11/2026 |
| Santa Bárbara d'Oeste | 31 | 26 | 0 | sem pesquisa |
| Nova Odessa | 15 | 11 | 0 | sem pesquisa |

Americana, observações dos últimos 30 dias (amostra de 14 de 58 postos, cobertura de 24%):

| Combustível | Mín. | Média | Máx. |
|---|---|---|---|
| Gasolina | R$ 5,99 | R$ 6,436 | R$ 6,69 |
| Etanol | R$ 3,97 | R$ 4,179 | R$ 4,39 |
| Diesel S10 | R$ 6,87 | R$ 7,345 | R$ 7,69 |

- Histórico de Americana em 2026: 1.216 observações de 32 postos diferentes, em 25 semanas com coleta.
- No país, 72% das observações consecutivas do mesmo posto (até 8 dias de intervalo) repetem o preço anterior. Isso é comportamento da fonte, não erro de importação: conferido contra o CSV bruto.

### Tempos medidos

| Operação | Tempo |
|---|---|
| Cadastro nacional (10 páginas, 2 s entre requisições), primeira carga | 131 s |
| Cadastro nacional, reimportação sem mudanças | 202 s (45.868 `ignored`, nada alterado) |
| Preços 4 semanas, gasolina/etanol (46.572 linhas) | 10,6 s + download |
| Preços 4 semanas, diesel/GNV (20.989 linhas) | 135 s. Lentidão pontual não reproduzida e sem causa identificada |
| Semestre 2026-01 (422.412 linhas, ZIP) | **29 s** + ~15 s de download |
| Consultas da API (`cheapest`, `nearby` 5 km, São Paulo com 200 postos, histórico) | 6–70 ms |

### Idempotência e histórico (verificados com os dados reais)

- **Reimportação dos dois arquivos semanais:** lotes 5 e 6 com status `SKIPPED` ("Identical file already imported"), nenhuma linha duplicada.
- **Reimportação do cadastro:** 0 inseridos, 0 alterados, 45.868 sem mudança.
- **Sobreposição entre arquivos:** o semestre e as 4 semanas se sobrepõem em datas; a restrição `UNIQUE (posto, combustível, data)` impede duplicidade.
- **Preços sem cadastro:** os preços importados enquanto a API de cadastro estava fora ficaram em `unmatched_price` e foram associados automaticamente quando o cadastro foi importado (66.236 linhas).

## 3. Critérios de aceitação

| Critério | Status | Evidência |
|---|---|---|
| Executar localmente com Docker Compose | **Atendido, com ressalva** | Postgres/PostGIS e API subiram com `docker compose up`, com health checks verdes. O estágio de build Maven do `Dockerfile` não pôde ser executado nesta máquina: o daemon Docker teve timeouts de TLS ao baixar `maven:3.9-eclipse-temurin-21` do Docker Hub. A imagem da API foi montada a partir do jar compilado localmente, sobre a mesma base `eclipse-temurin:21-jre` |
| Importar dados reais da ANP | Atendido | Seção 2 |
| Postos reais de Americana/SP | Atendido | 58 postos, 48 no mapa |
| Relacionar preços reais aos postos | Atendido | 96–98% por CNPJ |
| Datas das observações corretas | Atendido | `collectedOn` = data do CSV (DATE). `imported_at` em UTC, separado |
| Listar preços por combustível | Atendido | `/api/v1/prices`, `/stations` e o app |
| Comparação de preços | Atendido | `/prices/cheapest`, ordenação por preço/distância, painel do município |
| Mapa com postos de coordenadas válidas | Atendido | App: aba "Postos" (flutter_map/OSM). Postos sem coordenada só na lista |
| Preservar histórico | Atendido | Teste `importIsIdempotentAndHistoryIsPreserved` + 25 semanas de Americana |
| Novas importações sem duplicidade | Atendido | Seção 2 |
| Calcular a economia corretamente | Atendido | Exemplo da especificação reproduzido em teste (−R$ 1,98) |
| Testes automatizados aprovados | Atendido | Seção 5 |
| Não depender de serviços pagos | Atendido | ANP, OpenStreetMap tiles (uso de desenvolvimento, com atribuição), PostGIS |

## 4. Erros e limitações encontrados

**Técnicos:**

- A API de cadastro da ANP ficou indisponível por cerca de 6 minutos durante a carga (HTTP 522 / conexão recusada). O pipeline registrou o lote como `FAILED` com a mensagem e seguiu; os preços não se perderam. Em produção, isso exige reexecução automática do cadastro, hoje mensal ou manual.
- Coordenadas: 14,5% dos postos sem coordenada; as demais estão "não validadas" pela própria ANP.
- A API não fornece nome fantasia: o app mostra a razão social.
- Distâncias em linha reta, não rodoviárias. Os rótulos deixam isso explícito.
- O significado de `situacaoConstatada` (ex.: `200`) não é documentado pela ANP; o código é guardado sem interpretação.

**De cobertura (o ponto mais sério para o produto):**

- Pesquisa amostral: em Americana, 14 de 58 postos (24%) têm preço nas últimas 4 semanas e 32 (55%) ao longo do semestre.
- Santa Bárbara d'Oeste e Nova Odessa não têm nenhum preço, e só 417 municípios do país são pesquisados.
- O dado chega com 3 a 13 dias de atraso: não substitui preço em tempo real.

**Comerciais:**

- Licença: os sites gov.br/anp declaram CC BY-ND 3.0 ("Sem Derivações"), o que conflita com a política de dados abertos federal. Precisa de confirmação formal da ANP antes do uso comercial (ver ANP_DATA_SOURCE_ANALYSIS.md §4).
- Tiles de `tile.openstreetmap.org` não podem ser usados em produção com tráfego relevante (política de uso). Um MVP precisa de provedor de tiles próprio ou contratado.

## 5. Testes

Backend (`mvn test`, JDK 25, Testcontainers `postgis/postgis:16-3.5`):

```
Tests run: 21  DomainParsingTest      (CNPJ, zeros à esquerda, moeda BR, datas, combustíveis, coordenadas)
Tests run: 6   AnpParsingTest         (CSV real UTF-8 BOM/CRLF/aspas, Latin-1 de 2021, linhas inválidas, JSON real do cadastro)
Tests run: 5   ImportPipelineIT       (upsert idempotente, sem correspondência → resolvido, idempotência + histórico, raio PostGIS, ordenação, dados antigos)
Tests run: 5   FuelApiIT              (endpoints via MockMvc, validação, proteção das importações)
Tests run: 1   DemoApplicationTests   (contexto + migrations)
Tests run: 38, Failures: 0, Errors: 0  — BUILD SUCCESS
```

Testes externos, separados dos determinísticos (`mvn test -Dgroups=external -Dtest.excludedGroups=`):

```
Tests run: 2, Failures: 0, Errors: 0   AnpLiveSourcesExternalTest (API de cadastro real, CSV semanal real)
```

App Flutter: ver a seção "Testes" do README do FuelPrice.

## 6. Estimativa de custo de infraestrutura

- **POC:** R$ 0. Tudo roda localmente e as fontes são gratuitas.
- **MVP:** estimativa, não cotação.
  - Uma VM pequena (2 vCPU, 4 GB) com Postgres/PostGIS e a API atende o volume medido (180 MB de banco por cerca de 1 ano de dados nacionais; carga semanal abaixo de 1 minuto).
  - Na faixa de US$ 10–25/mês em provedores de VPS, mais um provedor de tiles de mapa, que tem plano gratuito limitado e é pago acima dele.

## 7. Recomendações

1. Obter da ANP a confirmação da licença para uso comercial. É o principal bloqueio.
2. Tratar a cobertura amostral como característica do produto: o app já diferencia "cadastrado", "com preço", "recente" e "antigo". Avaliar preço informado pelo usuário para os municípios sem pesquisa.
3. Agendar reexecução do cadastro em caso de falha (retry com backoff de horas) e um alerta quando o lote falhar.
4. Importar o semestre anterior para completar 12 meses de histórico.
5. Publicar a API com HTTPS e chave de importação. Trocar o provedor de tiles antes de abrir para usuários.

## 8. Avaliação final: **CONDITIONAL GO**

**Tecnicamente, a POC está comprovada:**

- A ANP entrega cadastro nacional com coordenadas (85%) e preços por CNPJ com associação de 96–98%.
- A ingestão é rápida (422 mil linhas em 29 s), idempotente e preserva o histórico.
- A API e o app mostram postos reais de Americana com preços reais e datas corretas.

**As condições para seguir com um MVP não são técnicas:**

1. Licença de reutilização comercial confirmada pela ANP.
2. Aceitação, no produto, de que o dado oficial é amostral e atrasado: 24% dos postos de Americana com preço nas últimas 4 semanas, nenhum em 2 das 5 cidades piloto, idade típica de 3 a 13 dias.

Para uma frota que compara preços médios por região, o dado basta. Para "qual posto mais barato agora perto de mim", o dado oficial sozinho não basta.
