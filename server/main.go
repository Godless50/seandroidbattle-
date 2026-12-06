package main

import (
	"crypto/subtle"
	"encoding/json"
	"log"
	"net"
	"net/http"
	"os"
	"strings"
	"time"

	"github.com/gorilla/websocket"
)

const defaultAppKey = "sb3_9fK2mP7xQ4vL8nR1wZ6cT0yB5hJ"

var upgrader = websocket.Upgrader{
	ReadBufferSize:  2048,
	WriteBufferSize: 2048,
	CheckOrigin: func(r *http.Request) bool {
		return true
	},
}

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

		for {
			_, raw, err := conn.ReadMessage()
			if err != nil {
				return
			}
			_ = conn.SetReadDeadline(time.Now().Add(65 * time.Second))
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
		_ = json.NewEncoder(w).Encode(store.Top(50))
	}

	healthHandler := func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"status":"ok"}`))
	}

	mux := http.NewServeMux()
	// Support both prefixed (/seabattle/...) and stripped (/...) reverse-proxy routes
	mux.HandleFunc("/seabattle/ws", wsHandler)
	mux.HandleFunc("/ws", wsHandler)
	mux.HandleFunc("/seabattle/api/leaderboard", leaderboardHandler)
	mux.HandleFunc("/api/leaderboard", leaderboardHandler)
	mux.HandleFunc("/seabattle/health", healthHandler)
	mux.HandleFunc("/health", healthHandler)

	srv := &http.Server{
		Addr:              addr,
		Handler:           mux,
		ReadHeaderTimeout: 10 * time.Second,
	}
	log.Printf("SeaBattle authoritative server listening on %s (data=%s)", addr, dataDir)
	log.Fatal(srv.ListenAndServe())
}
