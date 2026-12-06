package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"sort"
	"sync"
	"time"
)

const (
	MaxScoredMatchesPerPairPerDay = 3
	MinTotalShotsForScoring       = 10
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

type SeasonChampion struct {
	Season string `json:"season"`
	Name   string `json:"name"`
	Points int    `json:"points"`
	Wins   int    `json:"wins"`
}

type StoreEnvelope struct {
	Season     string                   `json:"season"`
	Records    map[string]*PlayerRecord `json:"records"`
	HallOfFame []SeasonChampion         `json:"hallOfFame"`
	PairDay    string                   `json:"pairDay"`
	PairCounts map[string]int           `json:"pairCounts"`
}

type LeaderboardResponse struct {
	Season     string           `json:"season"`
	Players    []PlayerRecord   `json:"players"`
	HallOfFame []SeasonChampion `json:"hallOfFame"`
}

type LeaderboardStore struct {
	mu         sync.RWMutex
	path       string
	season     string
	records    map[string]*PlayerRecord
	hallOfFame []SeasonChampion
	pairDay    string
	pairCounts map[string]int

	dirtyCh chan struct{}
	stopCh  chan struct{}
	doneCh  chan struct{}
}

func currentSeasonTag() string {
	return time.Now().Format("2006-01")
}

func currentDayTag() string {
	return time.Now().Format("2006-01-02")
}

func NewLeaderboardStore(dataDir string) *LeaderboardStore {
	_ = os.MkdirAll(dataDir, 0o755)
	s := &LeaderboardStore{
		path:       filepath.Join(dataDir, "leaderboard.json"),
		season:     currentSeasonTag(),
		records:    make(map[string]*PlayerRecord),
		hallOfFame: make([]SeasonChampion, 0),
		pairDay:    currentDayTag(),
		pairCounts: make(map[string]int),
		dirtyCh:    make(chan struct{}, 1),
		stopCh:     make(chan struct{}),
		doneCh:     make(chan struct{}),
	}
	s.load()
	go s.flushLoop()
	return s
}

func (s *LeaderboardStore) load() {
	raw, err := os.ReadFile(s.path)
	if err != nil {
		return
	}
	var env StoreEnvelope
	if err := json.Unmarshal(raw, &env); err == nil && env.Season != "" {
		s.season = env.Season
		if env.Records != nil {
			for k, v := range env.Records {
				v.Token = k
				s.records[k] = v
			}
		}
		if env.HallOfFame != nil {
			s.hallOfFame = env.HallOfFame
		}
		if env.PairDay == currentDayTag() && env.PairCounts != nil {
			s.pairDay = env.PairDay
			s.pairCounts = env.PairCounts
		}
		s.rollSeasonLocked()
		return
	}

	// Backward compatibility with v3 flat map format
	var legacy map[string]*PlayerRecord
	if err := json.Unmarshal(raw, &legacy); err == nil && legacy != nil {
		for k, v := range legacy {
			v.Token = k
			s.records[k] = v
		}
	}
}

func (s *LeaderboardStore) rollSeasonLocked() {
	nowSeason := currentSeasonTag()
	if s.season == nowSeason {
		return
	}
	// Archive previous season winner into Hall of Fame
	top := s.topLocked(1)
	if len(top) > 0 && top[0].Points > 0 {
		s.hallOfFame = append([]SeasonChampion{{
			Season: s.season,
			Name:   top[0].Name,
			Points: top[0].Points,
			Wins:   top[0].Wins,
		}}, s.hallOfFame...)
		if len(s.hallOfFame) > 24 {
			s.hallOfFame = s.hallOfFame[:24]
		}
	}
	s.season = nowSeason
	s.records = make(map[string]*PlayerRecord)
	s.scheduleFlush()
}

func (s *LeaderboardStore) scheduleFlush() {
	select {
	case s.dirtyCh <- struct{}{}:
	default:
	}
}

func (s *LeaderboardStore) flushLoop() {
	defer close(s.doneCh)
	ticker := time.NewTicker(5 * time.Second)
	defer ticker.Stop()
	dirty := false
	for {
		select {
		case <-s.dirtyCh:
			dirty = true
		case <-ticker.C:
			if dirty {
				s.flushNow()
				dirty = false
			}
		case <-s.stopCh:
			if dirty {
				s.flushNow()
			}
			return
		}
	}
}

func (s *LeaderboardStore) flushNow() {
	// Serialize snapshot under short RLock, write disk outside lock
	s.mu.RLock()
	env := StoreEnvelope{
		Season:     s.season,
		Records:    s.records,
		HallOfFame: s.hallOfFame,
		PairDay:    s.pairDay,
		PairCounts: s.pairCounts,
	}
	raw, err := json.MarshalIndent(env, "", "  ")
	s.mu.RUnlock()
	if err != nil {
		return
	}
	tmp := s.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err == nil {
		_ = os.Rename(tmp, s.path)
	}
}

func (s *LeaderboardStore) Close() {
	close(s.stopCh)
	<-s.doneCh
	s.flushNow()
}

func makePairKey(t1, t2 string) string {
	if t1 < t2 {
		return t1 + "|" + t2
	}
	return t2 + "|" + t1
}

// CheckAndMarkPairScored enforces daily anti-farm limit between two players.
func (s *LeaderboardStore) CheckAndMarkPairScored(t1, t2 string) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	today := currentDayTag()
	if s.pairDay != today {
		s.pairDay = today
		s.pairCounts = make(map[string]int)
	}
	key := makePairKey(t1, t2)
	if s.pairCounts[key] >= MaxScoredMatchesPerPairPerDay {
		return false
	}
	s.pairCounts[key]++
	s.scheduleFlush()
	return true
}

func (s *LeaderboardStore) RecordResult(token, name string, won bool, shipsSunk, shotsFired, shotsHit int, scored bool) int {
	if !scored {
		return 0
	}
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

	s.rollSeasonLocked()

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

	s.scheduleFlush()
	return pts
}

func (s *LeaderboardStore) topLocked(limit int) []PlayerRecord {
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

func (s *LeaderboardStore) SnapshotResponse(limit int) LeaderboardResponse {
	s.mu.Lock()
	s.rollSeasonLocked()
	resp := LeaderboardResponse{
		Season:     s.season,
		Players:    s.topLocked(limit),
		HallOfFame: append([]SeasonChampion(nil), s.hallOfFame...),
	}
	s.mu.Unlock()
	return resp
}
