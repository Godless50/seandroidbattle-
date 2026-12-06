package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"sort"
	"sync"
)

type PlayerRecord struct {
	Token      string `json:"-"`
	Name       string `json:"name"`
	Wins       int    `json:"wins"`
	Losses     int    `json:"losses"`
	Points     int    `json:"points"`
	ShipsSunk  int    `json:"shipsSunk"`
	ShotsFired int    `json:"shotsFired"`
	ShotsHit   int    `json:"shotsHit"`
}

type LeaderboardStore struct {
	mu      sync.RWMutex
	path    string
	records map[string]*PlayerRecord
}

func NewLeaderboardStore(dataDir string) *LeaderboardStore {
	_ = os.MkdirAll(dataDir, 0o755)
	s := &LeaderboardStore{
		path:    filepath.Join(dataDir, "leaderboard.json"),
		records: make(map[string]*PlayerRecord),
	}
	s.load()
	return s
}

func (s *LeaderboardStore) load() {
	raw, err := os.ReadFile(s.path)
	if err != nil {
		return
	}
	var loaded map[string]*PlayerRecord
	if err := json.Unmarshal(raw, &loaded); err == nil && loaded != nil {
		for k, v := range loaded {
			v.Token = k
			s.records[k] = v
		}
	}
}

func (s *LeaderboardStore) saveLocked() {
	raw, err := json.MarshalIndent(s.records, "", "  ")
	if err != nil {
		return
	}
	tmp := s.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err == nil {
		_ = os.Rename(tmp, s.path)
	}
}

func (s *LeaderboardStore) RecordResult(token, name string, won bool, shipsSunk, shotsFired, shotsHit int) int {
	acc := 0
	if shotsFired > 0 {
		acc = (shotsHit * 100) / shotsFired
	}
	pts := shipsSunk * 10
	if won {
		pts += 100
	}
	if acc >= 40 {
		pts += 25
	}

	s.mu.Lock()
	defer s.mu.Unlock()

	rec, ok := s.records[token]
	if !ok {
		rec = &PlayerRecord{Token: token, Name: name}
		s.records[token] = rec
	}
	if name != "" {
		rec.Name = name
	}
	if won {
		rec.Wins++
	} else {
		rec.Losses++
	}
	rec.Points += pts
	rec.ShipsSunk += shipsSunk
	rec.ShotsFired += shotsFired
	rec.ShotsHit += shotsHit

	s.saveLocked()
	return pts
}

func (s *LeaderboardStore) Top(limit int) []PlayerRecord {
	s.mu.RLock()
	defer s.mu.RUnlock()

	out := make([]PlayerRecord, 0, len(s.records))
	for _, rec := range s.records {
		out = append(out, *rec)
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Points != out[j].Points {
			return out[i].Points > out[j].Points
		}
		if out[i].Wins != out[j].Wins {
			return out[i].Wins > out[j].Wins
		}
		return out[i].Name < out[j].Name
	})
	if len(out) > limit {
		out = out[:limit]
	}
	return out
}
