package main

import (
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"log"
	mathrand "math/rand"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

const (
	TurnDurationSeconds      = 45
	DisconnectGraceSeconds   = 60
	MaxConsecutiveTimeouts   = 3
	MaxRoomFailedAuthAttempt = 8
)

type Client struct {
	conn      *websocket.Conn
	send      chan []byte
	hub       *Hub
	token     string
	name      string
	ip        string
	authed    bool
	roomCode  string
	matchID   string
	closeOnce sync.Once
}

func (c *Client) SendJSON(v any) {
	data, err := json.Marshal(v)
	if err != nil {
		return
	}
	select {
	case c.send <- data:
	default:
	}
}

func (c *Client) Close() {
	c.closeOnce.Do(func() {
		close(c.send)
		_ = c.conn.Close()
	})
}

type PrivateRoom struct {
	Code           string
	SaltHex        string
	PassHashHex    string
	Host           *Client
	CreatedAt      time.Time
	FailedAttempts int
}

type MatchPlayer struct {
	Token               string
	Name                string
	Client              *Client
	Board               *ServerBoard
	Ready               bool
	RematchRequested    bool
	ShotsFired          int
	ShotsHit            int
	ConsecutiveTimeouts int
	DisconnectTimer     *time.Timer
}

type Match struct {
	ID          string
	Players     [2]*MatchPlayer
	TurnIdx     int
	Phase       string // "PLACEMENT", "BATTLE", "OVER"
	TurnTimer   *time.Timer
	TurnSeq     int
	CreatedAt   time.Time
}

type Hub struct {
	mu       sync.Mutex
	appKey   string
	store    *LeaderboardStore
	clients  map[*Client]bool
	byToken  map[string]*Client
	queue    []*Client
	rooms    map[string]*PrivateRoom
	matches  map[string]*Match
	ipCounts map[string]int
}

func NewHub(appKey string, store *LeaderboardStore) *Hub {
	return &Hub{
		appKey:   appKey,
		store:    store,
		clients:  make(map[*Client]bool),
		byToken:  make(map[string]*Client),
		rooms:    make(map[string]*PrivateRoom),
		matches:  make(map[string]*Match),
		ipCounts: make(map[string]int),
	}
}

func (h *Hub) CanAcceptIP(ip string) bool {
	h.mu.Lock()
	defer h.mu.Unlock()
	return h.ipCounts[ip] < 12
}

func (h *Hub) Register(c *Client) {
	h.mu.Lock()
	h.clients[c] = true
	h.ipCounts[c.ip]++
	h.mu.Unlock()
}

func (h *Hub) Unregister(c *Client) {
	h.mu.Lock()
	defer h.mu.Unlock()

	if !h.clients[c] {
		return
	}
	delete(h.clients, c)
	if h.ipCounts[c.ip] > 0 {
		h.ipCounts[c.ip]--
	}
	if h.byToken[c.token] == c {
		delete(h.byToken, c.token)
	}

	h.removeFromQueueLocked(c)
	h.closeHostedRoomLocked(c)

	if c.matchID != "" {
		if m, ok := h.matches[c.matchID]; ok {
			h.handlePlayerDisconnectLocked(m, c)
		}
	}
	h.broadcastStatsLocked()
}

type IncomingMsg struct {
	Type     string     `json:"type"`
	Token    string     `json:"token"`
	Name     string     `json:"name"`
	AppKey   string     `json:"appKey"`
	Code     string     `json:"code"`
	Password string     `json:"password"`
	Ships    [][][2]int `json:"ships"`
	X        int        `json:"x"`
	Y        int        `json:"y"`
}

func (h *Hub) HandleMessage(c *Client, raw []byte) {
	var msg IncomingMsg
	if err := json.Unmarshal(raw, &msg); err != nil {
		c.SendJSON(map[string]any{"type": "ERROR", "message": "Неверный формат команды"})
		return
	}

	h.mu.Lock()
	defer h.mu.Unlock()

	if msg.Type == "HELLO" {
		if h.appKey != "" && subtle.ConstantTimeCompare([]byte(msg.AppKey), []byte(h.appKey)) != 1 {
			c.SendJSON(map[string]any{"type": "ERROR", "message": "Устаревшая версия клиента"})
			c.Close()
			return
		}
		tok := strings.TrimSpace(msg.Token)
		if len(tok) < 8 || len(tok) > 80 {
			tok = randomHex(16)
		}
		name := sanitizeName(msg.Name)
		c.token = tok
		c.name = name
		c.authed = true

		// Close stale connection for same token if any
		if prev, exists := h.byToken[tok]; exists && prev != c {
			prev.SendJSON(map[string]any{"type": "ERROR", "message": "Открыто новое подключение с этим профилем"})
			prev.Close()
		}
		h.byToken[tok] = c

		c.SendJSON(map[string]any{
			"type":    "WELCOME",
			"online":  len(h.clients),
			"inQueue": len(h.queue),
		})
		h.broadcastStatsLocked()
		return
	}

	if !c.authed {
		c.SendJSON(map[string]any{"type": "ERROR", "message": "Требуется авторизация сессии"})
		return
	}

	switch msg.Type {
	case "SET_NAME":
		c.name = sanitizeName(msg.Name)

	case "QUICK_JOIN":
		if c.matchID != "" {
			return
		}
		h.closeHostedRoomLocked(c)
		h.removeFromQueueLocked(c)
		h.queue = append(h.queue, c)
		c.SendJSON(map[string]any{"type": "QUEUE_JOINED", "inQueue": len(h.queue)})
		h.tryPairQueueLocked()
		h.broadcastStatsLocked()

	case "QUICK_CANCEL":
		h.removeFromQueueLocked(c)
		c.SendJSON(map[string]any{"type": "QUEUE_LEFT"})
		h.broadcastStatsLocked()

	case "ROOM_CREATE":
		if c.matchID != "" {
			return
		}
		pass := strings.TrimSpace(msg.Password)
		if len(pass) < 2 || len(pass) > 32 {
			c.SendJSON(map[string]any{"type": "ERROR", "message": "Пароль должен быть от 2 до 32 символов"})
			return
		}
		h.removeFromQueueLocked(c)
		h.closeHostedRoomLocked(c)

		code := sanitizeRoomCode(msg.Code)
		if code == "" {
			code = h.generateUniqueRoomCodeLocked()
		} else if _, taken := h.rooms[code]; taken {
			c.SendJSON(map[string]any{"type": "ERROR", "message": "Комната с таким кодом уже занята"})
			return
		}

		salt := randomHex(12)
		hash := hashRoomPassword(salt, pass)
		h.rooms[code] = &PrivateRoom{
			Code:        code,
			SaltHex:     salt,
			PassHashHex: hash,
			Host:        c,
			CreatedAt:   time.Now(),
		}
		c.roomCode = code
		c.SendJSON(map[string]any{"type": "ROOM_CREATED", "code": code})

	case "ROOM_JOIN":
		if c.matchID != "" {
			return
		}
		code := sanitizeRoomCode(msg.Code)
		pass := strings.TrimSpace(msg.Password)
		room, ok := h.rooms[code]
		if !ok {
			c.SendJSON(map[string]any{"type": "ERROR", "message": "Комната не найдена"})
			return
		}
		if room.Host == c || room.Host.token == c.token {
			c.SendJSON(map[string]any{"type": "ERROR", "message": "Нельзя войти в собственную комнату"})
			return
		}
		if room.FailedAttempts >= MaxRoomFailedAuthAttempt {
			c.SendJSON(map[string]any{"type": "ERROR", "message": "Слишком много неверных попыток пароля"})
			return
		}
		attemptHash := hashRoomPassword(room.SaltHex, pass)
		if subtle.ConstantTimeCompare([]byte(attemptHash), []byte(room.PassHashHex)) != 1 {
			room.FailedAttempts++
			c.SendJSON(map[string]any{"type": "ERROR", "message": "Неверный пароль комнаты"})
			return
		}
		delete(h.rooms, code)
		room.Host.roomCode = ""
		h.removeFromQueueLocked(c)
		h.createMatchLocked(room.Host, c)

	case "SUBMIT_FLEET":
		m, ok := h.matches[c.matchID]
		if !ok || m.Phase != "PLACEMENT" {
			return
		}
		pIdx := h.playerIndexLocked(m, c)
		if pIdx < 0 {
			return
		}
		board, err := ValidateAndBuildBoard(msg.Ships)
		if err != nil {
			c.SendJSON(map[string]any{"type": "ERROR", "message": "Некорректная расстановка: " + err.Error()})
			return
		}
		m.Players[pIdx].Board = board
		m.Players[pIdx].Ready = true

		other := m.Players[1-pIdx]
		if other.Client != nil {
			other.Client.SendJSON(map[string]any{"type": "OPPONENT_READY"})
		}

		if m.Players[0].Ready && m.Players[1].Ready {
			m.Phase = "BATTLE"
			m.TurnIdx = mathrand.Intn(2)
			for idx, p := range m.Players {
				if p.Client != nil {
					p.Client.SendJSON(map[string]any{
						"type":        "BATTLE_START",
						"yourTurn":    idx == m.TurnIdx,
						"turnSeconds": TurnDurationSeconds,
					})
				}
			}
			h.resetTurnTimerLocked(m)
		}

	case "SHOT":
		m, ok := h.matches[c.matchID]
		if !ok || m.Phase != "BATTLE" {
			return
		}
		pIdx := h.playerIndexLocked(m, c)
		if pIdx != m.TurnIdx {
			c.SendJSON(map[string]any{"type": "ERROR", "message": "Сейчас ход соперника"})
			return
		}
		m.Players[pIdx].ConsecutiveTimeouts = 0
		h.processShotLocked(m, pIdx, msg.X, msg.Y, false)

	case "REMATCH":
		m, ok := h.matches[c.matchID]
		if !ok || m.Phase != "OVER" {
			return
		}
		pIdx := h.playerIndexLocked(m, c)
		if pIdx < 0 {
			return
		}
		m.Players[pIdx].RematchRequested = true
		other := m.Players[1-pIdx]
		if m.Players[0].RematchRequested && m.Players[1].RematchRequested {
			m.Phase = "PLACEMENT"
			for idx, p := range m.Players {
				p.Board = nil
				p.Ready = false
				p.RematchRequested = false
				p.ShotsFired = 0
				p.ShotsHit = 0
				p.ConsecutiveTimeouts = 0
				if p.Client != nil {
					p.Client.SendJSON(map[string]any{
						"type":         "REMATCH_START",
						"opponentName": m.Players[1-idx].Name,
					})
				}
			}
		} else if other.Client != nil {
			other.Client.SendJSON(map[string]any{"type": "REMATCH_OFFER"})
		}

	case "LEAVE":
		h.removeFromQueueLocked(c)
		h.closeHostedRoomLocked(c)
		if c.matchID != "" {
			if m, ok := h.matches[c.matchID]; ok {
				h.forfeitMatchLocked(m, c, "Соперник покинул бой")
			}
		}
		h.broadcastStatsLocked()
	}
}

func (h *Hub) tryPairQueueLocked() {
	for len(h.queue) >= 2 {
		// Pick two random distinct waiting clients
		i1 := mathrand.Intn(len(h.queue))
		c1 := h.queue[i1]
		h.queue = append(h.queue[:i1], h.queue[i1+1:]...)

		i2 := mathrand.Intn(len(h.queue))
		c2 := h.queue[i2]
		h.queue = append(h.queue[:i2], h.queue[i2+1:]...)

		if c1 == c2 || c1.token == c2.token {
			h.queue = append(h.queue, c1)
			break
		}
		h.createMatchLocked(c1, c2)
	}
}

func (h *Hub) createMatchLocked(c1, c2 *Client) {
	id := randomHex(8)
	first := mathrand.Intn(2)
	m := &Match{
		ID: id,
		Players: [2]*MatchPlayer{
			{Token: c1.token, Name: c1.name, Client: c1},
			{Token: c2.token, Name: c2.name, Client: c2},
		},
		TurnIdx:   first,
		Phase:     "PLACEMENT",
		CreatedAt: time.Now(),
	}
	h.matches[id] = m
	c1.matchID = id
	c2.matchID = id

	log.Printf("[MATCH %s] %s vs %s", id, c1.name, c2.name)
	c1.SendJSON(map[string]any{
		"type":         "MATCH_FOUND",
		"roomId":       id,
		"opponentName": c2.name,
		"yourTurn":     first == 0,
	})
	c2.SendJSON(map[string]any{
		"type":         "MATCH_FOUND",
		"roomId":       id,
		"opponentName": c1.name,
		"yourTurn":     first == 1,
	})
}

func (h *Hub) processShotLocked(m *Match, shooterIdx, x, y int, isAuto bool) {
	defenderIdx := 1 - shooterIdx
	shooter := m.Players[shooterIdx]
	defender := m.Players[defenderIdx]
	if defender.Board == nil {
		return
	}

	outcome, sunkCells, err := defender.Board.ReceiveShot(x, y)
	if err != nil {
		if !isAuto && shooter.Client != nil {
			shooter.Client.SendJSON(map[string]any{"type": "ERROR", "message": err.Error()})
		}
		return
	}

	shooter.ShotsFired++
	if outcome == "HIT" || outcome == "SUNK" {
		shooter.ShotsHit++
	}

	if outcome == "MISS" {
		m.TurnIdx = defenderIdx
	}

	for idx, p := range m.Players {
		if p.Client != nil {
			p.Client.SendJSON(map[string]any{
				"type":          "SHOT_EVENT",
				"isMyShot":      idx == shooterIdx,
				"x":             x,
				"y":             y,
				"outcome":       outcome,
				"sunk":          sunkCells,
				"nextTurnIsYou": idx == m.TurnIdx,
				"turnSeconds":   TurnDurationSeconds,
				"isAuto":        isAuto,
			})
		}
	}

	if defender.Board.AllSunk() {
		h.finishMatchLocked(m, shooterIdx, "Весь вражеский флот уничтожен!")
		return
	}

	h.resetTurnTimerLocked(m)
}

func (h *Hub) resetTurnTimerLocked(m *Match) {
	if m.TurnTimer != nil {
		m.TurnTimer.Stop()
	}
	m.TurnSeq++
	seq := m.TurnSeq
	matchID := m.ID
	m.TurnTimer = time.AfterFunc(time.Duration(TurnDurationSeconds)*time.Second, func() {
		h.mu.Lock()
		defer h.mu.Unlock()
		cur, ok := h.matches[matchID]
		if !ok || cur.Phase != "BATTLE" || cur.TurnSeq != seq {
			return
		}
		shooterIdx := cur.TurnIdx
		shooter := cur.Players[shooterIdx]
		shooter.ConsecutiveTimeouts++
		if shooter.ConsecutiveTimeouts >= MaxConsecutiveTimeouts {
			h.finishMatchLocked(cur, 1-shooterIdx, "Техническая победа: соперник не ходил 3 хода подряд")
			return
		}
		defender := cur.Players[1-shooterIdx]
		if defender.Board != nil {
			if rx, ry, ok := defender.Board.PickRandomValidTarget(); ok {
				h.processShotLocked(cur, shooterIdx, rx, ry, true)
			}
		}
	})
}

func (h *Hub) finishMatchLocked(m *Match, winnerIdx int, reason string) {
	if m.Phase == "OVER" {
		return
	}
	m.Phase = "OVER"
	if m.TurnTimer != nil {
		m.TurnTimer.Stop()
		m.TurnTimer = nil
	}

	for idx, p := range m.Players {
		other := m.Players[1-idx]
		won := idx == winnerIdx
		enemySunk := 0
		if other.Board != nil {
			enemySunk = other.Board.SunkCount()
		}
		mySunk := 0
		if p.Board != nil {
			mySunk = p.Board.SunkCount()
		}
		pts := h.store.RecordResult(p.Token, p.Name, won, enemySunk, p.ShotsFired, p.ShotsHit)
		acc := 0
		if p.ShotsFired > 0 {
			acc = (p.ShotsHit * 100) / p.ShotsFired
		}
		if p.Client != nil {
			p.Client.SendJSON(map[string]any{
				"type":         "GAME_OVER",
				"won":          won,
				"reason":       reason,
				"earnedPoints": pts,
				"mySunk":       mySunk,
				"enemySunk":    enemySunk,
				"accuracy":     acc,
			})
		}
	}
}

func (h *Hub) forfeitMatchLocked(m *Match, leaver *Client, reason string) {
	pIdx := h.playerIndexLocked(m, leaver)
	if pIdx < 0 {
		return
	}
	leaver.matchID = ""
	m.Players[pIdx].Client = nil
	if m.Phase != "OVER" {
		h.finishMatchLocked(m, 1-pIdx, reason)
	}
	other := m.Players[1-pIdx]
	if other.Client != nil {
		other.Client.matchID = ""
	}
	delete(h.matches, m.ID)
}

func (h *Hub) handlePlayerDisconnectLocked(m *Match, c *Client) {
	h.forfeitMatchLocked(m, c, "У соперника разорвалась связь")
}

func (h *Hub) playerIndexLocked(m *Match, c *Client) int {
	if m.Players[0].Client == c {
		return 0
	}
	if m.Players[1].Client == c {
		return 1
	}
	return -1
}

func (h *Hub) removeFromQueueLocked(c *Client) {
	for i, q := range h.queue {
		if q == c {
			h.queue = append(h.queue[:i], h.queue[i+1:]...)
			return
		}
	}
}

func (h *Hub) closeHostedRoomLocked(c *Client) {
	if c.roomCode != "" {
		if r, ok := h.rooms[c.roomCode]; ok && r.Host == c {
			delete(h.rooms, c.roomCode)
		}
		c.roomCode = ""
	}
}

func (h *Hub) broadcastStatsLocked() {
	msg := map[string]any{
		"type":    "STATS",
		"online":  len(h.clients),
		"inQueue": len(h.queue),
	}
	for c := range h.clients {
		if c.authed && c.matchID == "" {
			c.SendJSON(msg)
		}
	}
}

func (h *Hub) generateUniqueRoomCodeLocked() string {
	const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
	for attempt := 0; attempt < 50; attempt++ {
		b := make([]byte, 5)
		for i := range b {
			b[i] = alphabet[mathrand.Intn(len(alphabet))]
		}
		code := string(b)
		if _, exists := h.rooms[code]; !exists {
			return code
		}
	}
	return strings.ToUpper(randomHex(3))
}

func sanitizeName(raw string) string {
	s := strings.TrimSpace(raw)
	runes := []rune(s)
	if len(runes) > 24 {
		runes = runes[:24]
	}
	if len(runes) == 0 {
		return "Капитан"
	}
	return string(runes)
}

func sanitizeRoomCode(raw string) string {
	s := strings.ToUpper(strings.TrimSpace(raw))
	var b strings.Builder
	for _, r := range s {
		if (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') {
			b.WriteRune(r)
			if b.Len() >= 12 {
				break
			}
		}
	}
	return b.String()
}

func hashRoomPassword(salt, password string) string {
	sum := sha256.Sum256([]byte(salt + ":" + password))
	return hex.EncodeToString(sum[:])
}

func randomHex(nBytes int) string {
	buf := make([]byte, nBytes)
	_, _ = rand.Read(buf)
	return hex.EncodeToString(buf)
}
