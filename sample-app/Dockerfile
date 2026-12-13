# syntax=docker/dockerfile:1.7

FROM node:22-alpine AS builder
WORKDIR /workspace

ARG SIMULATE_UNIT_TEST_FAILURE=false
ENV SIMULATE_UNIT_TEST_FAILURE=${SIMULATE_UNIT_TEST_FAILURE}

COPY package.json ./
COPY src ./src
COPY tests ./tests

RUN npm test

FROM node:22-alpine AS runtime
WORKDIR /app

ARG APP_COMMIT_SHA=local
ENV NODE_ENV=production \
    PORT=3000 \
    APP_COMMIT_SHA=${APP_COMMIT_SHA}

RUN addgroup -S appgroup && adduser -S appuser -G appgroup

COPY --from=builder --chown=appuser:appgroup /workspace/package.json ./
COPY --from=builder --chown=appuser:appgroup /workspace/src ./src

USER appuser
EXPOSE 3000

HEALTHCHECK --interval=10s --timeout=3s --retries=3 \
    CMD wget --spider -q http://127.0.0.1:3000/health || exit 1

CMD ["node", "src/server.js"]
