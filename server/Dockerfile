FROM golang:1.22-alpine AS builder
WORKDIR /src
COPY go.mod ./
COPY *.go ./
RUN go mod tidy && CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/seabattle-server .

FROM alpine:3.20
RUN adduser -D -u 10001 seabattle && mkdir -p /data && chown seabattle:seabattle /data
COPY --from=builder /out/seabattle-server /usr/local/bin/seabattle-server
USER seabattle
WORKDIR /data
EXPOSE 8080
ENV SEABATTLE_ADDR=:8080
ENV SEABATTLE_DATA_DIR=/data
ENTRYPOINT ["/usr/local/bin/seabattle-server"]
