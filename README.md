# Trade Mind Engine (Backend Batch)

Motor de análise técnica diária do **Trade Mind** em **Java 21 + Spring Boot (CLI sem banco de dados)** que analisa **25 criptomoedas (CoinGecko)** e **50 ações da B3 (Brapi)** e publica um snapshot JSON estático (`latest.json` + `snapshots/YYYY-MM-DD.json`) no **Cloudflare R2** via **GitHub Actions**.

## Arquitetura

- **Sem banco de dados 24/7 e sem servidor web ocioso.**
- Execução diária às **18:30 BRT (`30 21 * * *` UTC)** pelo workflow [.github/workflows/daily-market-scan.yml](.github/workflows/daily-market-scan.yml).
- **Publicação atômica com validação de integridade:** se a coleta ficar abaixo do limiar mínimo configurado, a publicação é abortada e o `latest.json` anterior permanece intacto em produção.
- **Indicadores calculados:**
  - **RSI(14)** com suavização de Wilder (padronizado para Cripto e B3).
  - **Volatilidade real** via desvio padrão dos retornos diários (calibrada por mercado).
  - **Perfil de Volume** relativo à média dos últimos 14 dias.
  - **Risco/Retorno (R/R)** com stop técnico abaixo do suporte e extensão em breakouts.
  - **Score de Oportunidade (0 a 10):** `35% RSI + 30% Volume + 35% R/R`.
  - **Diagnóstico completo, sinais, plano de ação, anotações e série de preços** para todos os ativos (Cripto e B3).

## Rodando localmente

```bash
# Testes unitários (sem rede e sem banco)
mvn test

# Gerar snapshot local (ex: direto para o frontend local)
export COINGECKO_API_KEY="sua-chave"
export BRAPI_API_TOKEN="seu-token"
export PUBLISHER_MODE=local
export LOCAL_OUTPUT_DIR=../trademind-frontend/public/data

mvn package -DskipTests
java -jar target/crypto-interpreter-*.jar
```

## Secrets necessários no GitHub Actions

Configure em **Settings → Secrets and variables → Actions**:
- `COINGECKO_API_KEY`
- `BRAPI_API_TOKEN`
- `R2_ENDPOINT` (ex: `https://<account-id>.r2.cloudflarestorage.com`)
- `R2_BUCKET` (ex: `trademind-data`)
- `R2_ACCESS_KEY_ID`
- `R2_SECRET_ACCESS_KEY`
