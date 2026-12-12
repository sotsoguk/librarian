# Stage 1: Build Web UI
FROM node:22-alpine AS web-builder
WORKDIR /src/web
COPY web/package.json web/package-lock.json* ./
RUN npm install
COPY web/ ./
RUN npm run build

# Stage 2: Build Go binary (pure Go, no CGO required)
FROM golang:1.24-alpine AS go-builder
WORKDIR /src/server
COPY server/ ./
COPY --from=web-builder /src/web/dist/ ./webdist/
RUN go mod tidy && CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /aglibrarian ./cmd/aglibrarian

# Stage 3: Minimal runtime image for Unraid
FROM alpine:3.21
RUN apk add --no-cache ca-certificates tzdata && \
    adduser -D -u 1000 aglibrarian && \
    mkdir -p /data/covers && \
    chown -R aglibrarian:aglibrarian /data

COPY --from=go-builder /aglibrarian /usr/local/bin/aglibrarian

USER aglibrarian
WORKDIR /data
VOLUME ["/data"]
EXPOSE 8080

ENV LISTEN_ADDR=:8080 \
    DATA_DIR=/data \
    COOKIE_SECURE=false

HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/api/v1/health || exit 1

ENTRYPOINT ["/usr/local/bin/aglibrarian"]
