package main

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/gorilla/websocket"
)

const defaultAppKey = "sb4_7xN3pK9mQ2vR8wL5cT1yB6hJ4zD"

// Strict CheckOrigin: native Android OkHttp clients send empty Origin header,
// preventing browser-based Cross-Site WebSocket Hijacking (CSWSH).
var upgrader = websocket.Upgrader{
	ReadBufferSize:  2048,
	WriteBufferSize: 2048,
	CheckOrigin: func(r *http.Request) bool {
		return r.Header.Get("Origin") == ""
	},
}

const privacyPolicyHTML = `<!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Политика конфиденциальности — Морской бой</title>
<style>body{font-family:system-ui,sans-serif;background:#061224;color:#e2e8f0;max-width:740px;margin:32px auto;padding:0 18px;line-height:1.6}h1,h2{color:#38bdf8}a{color:#2dd4bf}</style>
</head><body>
<h1>Политика конфиденциальности — «Морской бой»</h1>
<p><strong>Дата обновления:</strong> 2026</p>
<h2>1. Какие данные обрабатываются</h2>
<ul>
<li>Выбранный пользователем игровой псевдоним (ник капитана).</li>
<li>Случайно сгенерированный анонимный идентификатор устройства (UUID) для сохранения позиции в турнирной таблице и возврата в бой при обрыве сети.</li>
<li>Игровая статистика (победы, поражения, потопленные корабли, точность выстрелов).</li>
</ul>
<h2>2. Чего мы НЕ собираем</h2>
<p>Приложение не собирает ФИО, электронную почту, номера телефонов, контакты, геолокацию, фотографии и платёжные данные. В игре отсутствует свободный текстовый чат.</p>
<h2>3. Разрешения устройства</h2>
<ul>
<li><strong>Интернет / Wi-Fi:</strong> онлайн-партии и игра в одной локальной Wi-Fi сети.</li>
<li><strong>Bluetooth:</strong> прямое локальное соединение двух смартфонов рядом без интернета (данные местоположения не собираются и не передаются).</li>
</ul>
<h2>4. Удаление данных</h2>
<p>Локальную статистику можно сбросить в разделе «Турнир → Сброс». Для удаления записи из онлайн-рейтинга очистите данные приложения (будет создан новый анонимный UUID); неактивные сезонные записи автоматически архивируются в начале нового месяца.</p>
</body></html>`

const landingHTML = `<!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Морской бой — Онлайн, Wi-Fi и Bluetooth</title>
<style>body{font-family:system-ui,sans-serif;background:linear-gradient(180deg,#040d1b,#0a2c4f);color:#f8fafc;min-height:100vh;margin:0;display:flex;align-items:center;justify-content:center;padding:20px}.card{background:rgba(13,34,61,.9);border:1px solid rgba(56,189,248,.4);border-radius:20px;max-width:520px;padding:28px;text-align:center}h1{color:#38bdf8;margin-top:0}ul{text-align:left;line-height:1.7;color:#cbd5e1}a{color:#38bdf8}</style>
</head><body><div class="card">
<h1>⚓ Морской бой</h1>
<p>Классическая игра для Android без навязчивой рекламы:</p>
<ul>
<li>🌐 <strong>Онлайн:</strong> случайный соперник и закрытые комнаты с паролем</li>
<li>📡 <strong>Wi-Fi:</strong> автопоиск игр в одной локальной сети</li>
<li>🔵 <strong>Bluetooth:</strong> дуэль вдвоём без интернета и роутера</li>
<li>🏆 <strong>Сезонный турнир:</strong> рейтинг, награды и умный бот</li>
</ul>
<p><a href="/seabattle/privacy">Политика конфиденциальности</a></p>
</div></body></html>`

func clientIP(r *http.Request) string {
	if xff := r.Header.Get("X-Real-IP"); xff != "" {
		return strings.TrimSpace(xff)
	}
	if xff := r.Header.Get("X-Forwarded-For"); xff != "" {
		parts := strings.Split(xff, ",")
		return strings.TrimSpace(parts[0])
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

type tokenBucket struct {
	tokens     float64
	maxTokens  float64
	refillRate float64
	last       time.Time
	violations int
}

func newTokenBucket() *tokenBucket {
	return &tokenBucket{
		tokens:     16,
		maxTokens:  16,
		refillRate: 8,
		last:       time.Now(),
	}
}

func (tb *tokenBucket) allow() bool {
	now := time.Now()
	elapsed := now.Sub(tb.last).Seconds()
	tb.last = now
	tb.tokens += elapsed * tb.refillRate
	if tb.tokens > tb.maxTokens {
		tb.tokens = tb.maxTokens
	}
	if tb.tokens < 1.0 {
		tb.violations++
		return false
	}
	tb.tokens -= 1.0
	return true
}

func main() {
	addr := os.Getenv("SEABATTLE_ADDR")
	if addr == "" {
		addr = ":8080"
	}
	dataDir := os.Getenv("SEABATTLE_DATA_DIR")
	if dataDir == "" {
		dataDir = "/data"
	}
	appKey := os.Getenv("SEABATTLE_APP_KEY")
	if appKey == "" {
		appKey = defaultAppKey
	}

	store := NewLeaderboardStore(dataDir)
	hub := NewHub(appKey, store)

	wsHandler := func(w http.ResponseWriter, r *http.Request) {
		ip := clientIP(r)
		if !hub.CanAcceptIP(ip) {
			http.Error(w, "too many connections", http.StatusTooManyRequests)
			return
		}
		conn, err := upgrader.Upgrade(w, r, nil)
		if err != nil {
			return
		}
		client := &Client{
			conn: conn,
			send: make(chan []byte, 32),
			hub:  hub,
			ip:   ip,
		}
		hub.Register(client)

		go func() {
			ticker := time.NewTicker(25 * time.Second)
			defer func() {
				ticker.Stop()
				client.Close()
			}()
			for {
				select {
				case msg, ok := <-client.send:
					_ = conn.SetWriteDeadline(time.Now().Add(10 * time.Second))
					if !ok {
						_ = conn.WriteMessage(websocket.CloseMessage, []byte{})
						return
					}
					if err := conn.WriteMessage(websocket.TextMessage, msg); err != nil {
						return
					}
				case <-ticker.C:
					_ = conn.SetWriteDeadline(time.Now().Add(10 * time.Second))
					if err := conn.WriteMessage(websocket.PingMessage, nil); err != nil {
						return
					}
				}
			}
		}()

		conn.SetReadLimit(8192)
		_ = conn.SetReadDeadline(time.Now().Add(65 * time.Second))
		conn.SetPongHandler(func(string) error {
			_ = conn.SetReadDeadline(time.Now().Add(65 * time.Second))
			return nil
		})

		defer func() {
			hub.Unregister(client)
			client.Close()
		}()

		limiter := newTokenBucket()
		for {
			_, raw, err := conn.ReadMessage()
			if err != nil {
				return
			}
			_ = conn.SetReadDeadline(time.Now().Add(65 * time.Second))
			if !limiter.allow() {
				if limiter.violations > 25 {
					return
				}
				continue
			}
			hub.HandleMessage(client, raw)
		}
	}

	leaderboardHandler := func(w http.ResponseWriter, r *http.Request) {
		if appKey != "" {
			got := r.Header.Get("X-Client-Key")
			if subtle.ConstantTimeCompare([]byte(got), []byte(appKey)) != 1 {
				http.Error(w, "forbidden", http.StatusForbidden)
				return
			}
		}
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		_ = json.NewEncoder(w).Encode(store.SnapshotResponse(50))
	}

	healthHandler := func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"status":"ok","version":"4.0"}`))
	}

	privacyHandler := func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = w.Write([]byte(privacyPolicyHTML))
	}

	landingHandler := func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = w.Write([]byte(landingHTML))
	}

	mux := http.NewServeMux()
	mux.HandleFunc("/seabattle/ws", wsHandler)
	mux.HandleFunc("/ws", wsHandler)
	mux.HandleFunc("/seabattle/api/leaderboard", leaderboardHandler)
	mux.HandleFunc("/api/leaderboard", leaderboardHandler)
	mux.HandleFunc("/seabattle/health", healthHandler)
	mux.HandleFunc("/health", healthHandler)
	mux.HandleFunc("/seabattle/privacy", privacyHandler)
	mux.HandleFunc("/privacy", privacyHandler)
	mux.HandleFunc("/seabattle/", landingHandler)
	mux.HandleFunc("/", landingHandler)

	srv := &http.Server{
		Addr:              addr,
		Handler:           mux,
		ReadHeaderTimeout: 10 * time.Second,
	}

	// Graceful shutdown on SIGINT / SIGTERM to guarantee leaderboard flush
	sigCh := make(chan os.Signal, 1)
	signal.Notify(sigCh, syscall.SIGINT, syscall.SIGTERM)
	go func() {
		<-sigCh
		log.Println("Shutting down SeaBattle server gracefully...")
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		_ = srv.Shutdown(ctx)
		hub.Stop()
		store.Close()
	}()

	log.Printf("SeaBattle v4.0 authoritative server listening on %s (data=%s)", addr, dataDir)
	if err := srv.ListenAndServe(); err != nil && err != http.ErrServerClosed {
		log.Fatal(err)
	}
}
