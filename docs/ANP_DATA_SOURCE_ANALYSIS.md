# Análise das fontes de dados da ANP

Investigação feita entre 02/12/2026 e 07/12/2026 com requisições reais (curl e os testes `@Tag("external")`).
Nenhuma fonte foi simulada.

## 1. API de revendedores (cadastro dos postos)

| Item | Resultado |
|---|---|
| Documentação | https://revendedoresapi.anp.gov.br/swagger/index.html (OpenAPI 3.0.1, `v1/swagger.json`) |
| Endpoint | `GET https://revendedoresapi.anp.gov.br/v1/combustivel` (há também `/v1/glp`) |
| Disponibilidade | HTTP 200 em todos os testes. Servida via Cloudflare |
| Autenticação | Nenhuma |
| Parâmetros | `cnpj`, `uf`, `municipio`, `numeropagina` (padrão 1) |
| Paginação | 5.000 registros por página. `searchPageFilter.totalRegistro` = 45.870 e `totalPagina` = 10 (país inteiro, 02/12/2026) |
| Limites de requisição | Não documentados e sem cabeçalhos de rate limit. O importador espera 2 s entre requisições |
| Sem resultado | HTTP 200 com `{"title":"Nenhum dado encontrado","data":[]}` (inclusive página além da última) |
| Filtro inválido | HTTP 400 `{"status":400,"errors":["CNPJ não é valido"]}` |
| Tamanho | ~5,7 MB por página de 5.000 registros |

Campos confirmados no contrato real:

| Pedido na especificação | Campo da ANP | Observação |
|---|---|---|
| CNPJ | `cnpj` | 14 dígitos sem máscara, zeros à esquerda preservados |
| Razão social | `razaoSocial` | |
| Nome fantasia | — | **Não existe** na API. `trade_name` fica nulo |
| Endereço | `endereco`, `complemento`, `bairro`, `cep` | Logradouro e número juntos: `"AVENIDA BRASIL,  1.789"` |
| Município / UF | `municipio`, `uf` | Maiúsculas sem acento (`SANTA BARBARA D'OESTE`) |
| Bandeira | `distribuidora` | `BANDEIRA BRANCA` = sem bandeira |
| Combustíveis | `produtos[].produto` | Nomes do cadastro (`GASOLINA C COMUM`, `ÓLEO DIESEL B S10 - COMUM`...), **diferentes** dos nomes do CSV de preços |
| Latitude / longitude | `latitude`, `longitude` | Texto decimal. 85,5% dos postos do país têm coordenada |
| Qualidade da coordenada | `validacao`, `estimativaAcuracia`, `dataObtencao`, `origemInformacao` | **Todas** as coordenadas vêm como "Posição Geográfica não validada" |
| Datum | `srid` = 4674 (SIRGAS 2000) | Diferença para WGS84 (4326) abaixo de 1 m. Gravado como 4326 |
| Situação cadastral | `situacaoConstatada` | Código numérico (`200`) ou vazio. O significado dos códigos não é documentado |
| Autorização | `autorizacao`, `dataPublicacao`, `codigoSIMP` | |

## 2. Série histórica de preços

Página: https://www.gov.br/anp/pt-br/centrais-de-conteudo/dados-abertos/serie-historica-de-precos-de-combustiveis
(metadados em `.../arquivos/shpc/metadados-serie-historica-precos-combustiveis-1.pdf`).

| Arquivo | URL | Conteúdo |
|---|---|---|
| Últimas 4 semanas: gasolina e etanol | `.../arquivos/shpc/qus/ultimas-4-semanas-gasolina-etanol.csv` | ~8 MB, ~44 mil linhas |
| Últimas 4 semanas: diesel e GNV | `.../arquivos/shpc/qus/ultimas-4-semanas-diesel-gnv.csv` | ~3,6 MB, ~24 mil linhas |
| Semestral automotivos | `.../arquivos/shpc/dsas/ca/ca-AAAA-0S.zip` (2022-02 em diante), `.csv` até 2021-02 | 2026-01: ZIP de 8,3 MB com CSV de 72 MB e 422 mil linhas |
| Mensal (2023+) | `.../arquivos/shpc/dsan/AAAA/precos-gasolina-etanol-MM.csv` | Mesmo layout |
| Histórico | Semestral desde 2004 | |

Formato (igual em todos os arquivos testados):

- Separador `;`, aspas `"` para campos que contêm `;` (ex.: complemento `"LOTE: 04;"`).
- Encoding **UTF-8 com BOM** e CRLF nos arquivos recentes. **ISO-8859-1** nos semestrais até 2021 (o leitor detecta automaticamente).
- Colunas: `Regiao - Sigla; Estado - Sigla; Municipio; Revenda; CNPJ da Revenda; Nome da Rua; Numero Rua; Complemento; Bairro; Cep; Produto; Data da Coleta; Valor de Venda; Valor de Compra; Unidade de Medida; Bandeira`.
- `CNPJ da Revenda` vem formatado e com espaço inicial: `" 08.220.930/0001-62"`.
- `Data da Coleta` em `dd/MM/yyyy`, sem hora. Guardada como `DATE`, sem conversão de fuso.
- `Valor de Venda` com vírgula decimal e 2 ou 3 casas (`5,89`, `5,699`). `Valor de Compra` vem vazio.
- `Produto`: `GASOLINA`, `GASOLINA ADITIVADA`, `ETANOL`, `DIESEL` (= S500), `DIESEL S10`, `GNV`.
- `Unidade de Medida`: `R$ / litro`, ou `R$ / m³` para GNV.
- Não há chave duplicada CNPJ + produto + data nos arquivos analisados, por isso ela é a chave de idempotência.

Atualização e cobertura:

- Pesquisa **semanal e amostral**, feita por empresa contratada (texto da página). O arquivo de 4 semanas tinha coletas até 27/11/2026 quando foi baixado, em 02/12/2026.
- Cobre **417 municípios** (100 em SP). Não é uma base de todos os postos.
- Cruzamento por CNPJ com o cadastro (país inteiro): 5.756 dos 5.878 CNPJs com preço (97,9%) existem na API de revendedores, e 5.237 deles (89%) têm coordenadas.

Cobertura dos municípios piloto (arquivo de 4 semanas e semestre 2026-01):

| Município | Postos no cadastro | Com coordenada | Postos com preço (4 semanas) | Postos com preço (1º sem./2026) |
|---|---|---|---|---|
| Americana | 58 | 48 | 14 | 32 |
| Sumaré | 47 | 41 | 21 | 34 |
| Limeira | 58 | 54 | 23 | 40 |
| Santa Bárbara d'Oeste | 32 | 27 | **0** | **0** |
| Nova Odessa | 15 | 11 | **0** | **0** |

Santa Bárbara d'Oeste e Nova Odessa **não fazem parte da pesquisa de preços**: os postos aparecem no cadastro e no mapa, mas sem preço.

## 3. Geolocalização

As coordenadas vêm da própria ANP, coletadas por agentes de fiscalização. Por isso **não foi implementada geocodificação externa**:

- Os ~15% sem coordenada continuam na listagem, mas não aparecem no mapa nem em buscas por raio.
- Coordenadas fora do retângulo do Brasil, zeradas ou não numéricas são descartadas (nunca inventadas).
- A confiabilidade fica exposta na API (`location.validation`, `accuracy`, `obtainedOn`, `source`).
- Próximo passo, se necessário: geocodificar só os postos sem coordenada, com cache, usando o Nominatim no limite de 1 req/s e com atribuição, ou uma instância própria. Não foi feito na POC.

## 4. Condições de uso

- O rodapé dos sites gov.br/anp diz: *"Todo o conteúdo deste site está publicado sob a licença Creative Commons Atribuição-SemDerivações 3.0 Não Adaptada"* (CC BY-ND 3.0).
- Os conjuntos estão no Portal de Dados Abertos (dados.gov.br), e a política de dados abertos do governo federal (Decreto 8.777/2016) prevê livre reutilização.
- Há conflito aparente: a cláusula "SemDerivações" da licença do site, aplicada literalmente, impediria publicar dados transformados (médias, rankings).
- **Ação necessária antes de um produto comercial:** confirmar com a ANP (e-SIC/Fala.BR) a licença do conjunto "Série Histórica de Preços de Combustíveis" e da API de revendedores. Até lá, o app sempre cita a fonte e a data da coleta.

## 5. Fonte mais adequada?

- Não foi encontrada fonte oficial com preço por posto mais frequente que a pesquisa semanal.
- Sistemas de preço em tempo real (aplicativos colaborativos, notas fiscais) são privados ou não oferecem API pública.
- A pesquisa da ANP é a única fonte oficial aberta com preço por CNPJ.
