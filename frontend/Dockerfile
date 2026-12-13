# syntax=docker/dockerfile:1.7

FROM node:26-alpine AS deps
WORKDIR /workspace

COPY package.json ./
RUN npm install

FROM node:26-alpine AS builder
WORKDIR /workspace

COPY --from=deps /workspace/node_modules ./node_modules
COPY . .

ENV NEXT_TELEMETRY_DISABLED=1
RUN npm run build

FROM node:26-alpine AS runtime
WORKDIR /app

ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    PORT=3000 \
    HOSTNAME=0.0.0.0

RUN addgroup -S appgroup && adduser -S appuser -G appgroup

COPY --from=builder --chown=appuser:appgroup /workspace/.next/standalone ./
COPY --from=builder --chown=appuser:appgroup /workspace/.next/static ./.next/static

USER appuser
EXPOSE 3000

CMD ["node", "server.js"]
