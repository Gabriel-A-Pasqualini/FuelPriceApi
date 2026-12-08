# Roadmap

## Antes de um MVP
1. **Licença:** confirmar com a ANP as condições de reutilização comercial (ver ANP_DATA_SOURCE_ANALYSIS.md §4).
2. **Cobertura:** a ANP pesquisa cerca de 24% dos postos de Americana em 4 semanas e nenhum em Santa Bárbara d'Oeste ou Nova Odessa. Avaliar uma fonte complementar (preço informado pelo usuário, com moderação) para os municípios sem pesquisa.
3. **Hospedagem:** publicar a API com HTTPS (o app em release bloqueia HTTP) e configurar `FUEL_IMPORT_API_KEY`.
4. **Carga histórica:** importar os semestrais (`semester:2025-02`, `2026-01`...) para ter histórico de 12 meses no painel.

## MVP
- Busca de municípios fora de SP (a API já aceita qualquer UF; o app filtra SP).
- Distância rodoviária (OSRM próprio ou serviço com plano gratuito) no lugar da linha reta, apenas na calculadora.
- Cache HTTP (ETag) nos endpoints de leitura; os dados mudam uma vez por semana.
- Testes de widget no app; CI rodando `mvn test` (Testcontainers) e `flutter test`.
- Remover os módulos de usuário mock (login com token fixo) ou terminá-los.

## Depois (fora do escopo da POC)
Assinaturas, autenticação de usuário final, gestão de frotas, alertas de preço, colaboração dos usuários e painel para donos de postos.
