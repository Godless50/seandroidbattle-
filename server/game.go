package main

import (
	"errors"
	"math/rand"
	"sort"
)

const BoardSize = 10

var ExpectedFleet = []int{4, 3, 3, 2, 2, 2, 1, 1, 1, 1}

const (
	CellEmpty = 0
	CellShip  = 1
	CellMiss  = 2
	CellHit   = 3
	CellSunk  = 4
)

type Point struct {
	X int
	Y int
}

type CellSnapshot struct {
	X     int    `json:"x"`
	Y     int    `json:"y"`
	State string `json:"state"`
}

type ServerShip struct {
	Cells []Point
	Hits  map[Point]bool
}

func (s *ServerShip) IsSunk() bool {
	return len(s.Hits) >= len(s.Cells)
}

type ServerBoard struct {
	Grid  [BoardSize][BoardSize]int
	Ships []*ServerShip
}

func ValidateAndBuildBoard(rawShips [][][2]int) (*ServerBoard, error) {
	if len(rawShips) != len(ExpectedFleet) {
		return nil, errors.New("должно быть ровно 10 кораблей")
	}

	board := &ServerBoard{}
	lengths := make([]int, 0, len(rawShips))

	for _, coords := range rawShips {
		if len(coords) < 1 || len(coords) > 4 {
			return nil, errors.New("некорректная длина корабля")
		}
		lengths = append(lengths, len(coords))

		pts := make([]Point, 0, len(coords))
		seen := make(map[Point]bool)
		minX, maxX := 99, -1
		minY, maxY := 99, -1

		for _, c := range coords {
			x, y := c[0], c[1]
			if x < 0 || x >= BoardSize || y < 0 || y >= BoardSize {
				return nil, errors.New("корабль выходит за границы поля")
			}
			p := Point{X: x, Y: y}
			if seen[p] {
				return nil, errors.New("дублирующиеся палубы корабля")
			}
			seen[p] = true
			pts = append(pts, p)
			if x < minX {
				minX = x
			}
			if x > maxX {
				maxX = x
			}
			if y < minY {
				minY = y
			}
			if y > maxY {
				maxY = y
			}
		}

		if minX != maxX && minY != maxY {
			return nil, errors.New("корабль должен быть прямой линией")
		}
		if minX == maxX && (maxY-minY+1) != len(pts) {
			return nil, errors.New("палубы корабля должны быть непрерывны")
		}
		if minY == maxY && (maxX-minX+1) != len(pts) {
			return nil, errors.New("палубы корабля должны быть непрерывны")
		}

		for _, p := range pts {
			for dy := -1; dy <= 1; dy++ {
				for dx := -1; dx <= 1; dx++ {
					nx, ny := p.X+dx, p.Y+dy
					if nx >= 0 && nx < BoardSize && ny >= 0 && ny < BoardSize {
						if board.Grid[ny][nx] == CellShip {
							return nil, errors.New("корабли не должны соприкасаться")
						}
					}
				}
			}
		}

		for _, p := range pts {
			board.Grid[p.Y][p.X] = CellShip
		}
		board.Ships = append(board.Ships, &ServerShip{
			Cells: pts,
			Hits:  make(map[Point]bool),
		})
	}

	sort.Slice(lengths, func(i, j int) bool { return lengths[i] > lengths[j] })
	for i := range ExpectedFleet {
		if lengths[i] != ExpectedFleet[i] {
			return nil, errors.New("неверный состав флота (нужно 4-3-3-2-2-2-1-1-1-1)")
		}
	}

	return board, nil
}

func (b *ServerBoard) ReceiveShot(x, y int) (string, [][2]int, error) {
	if x < 0 || x >= BoardSize || y < 0 || y >= BoardSize {
		return "", nil, errors.New("выстрел за пределы поля")
	}
	cur := b.Grid[y][x]
	if cur == CellMiss || cur == CellHit || cur == CellSunk {
		return "", nil, errors.New("в эту клетку уже стреляли")
	}
	if cur == CellEmpty {
		b.Grid[y][x] = CellMiss
		return "MISS", nil, nil
	}

	b.Grid[y][x] = CellHit
	target := Point{X: x, Y: y}
	for _, ship := range b.Ships {
		for _, cell := range ship.Cells {
			if cell == target {
				ship.Hits[target] = true
				if ship.IsSunk() {
					sunkCoords := make([][2]int, 0, len(ship.Cells))
					for _, sc := range ship.Cells {
						b.Grid[sc.Y][sc.X] = CellSunk
						sunkCoords = append(sunkCoords, [2]int{sc.X, sc.Y})
						for dy := -1; dy <= 1; dy++ {
							for dx := -1; dx <= 1; dx++ {
								nx, ny := sc.X+dx, sc.Y+dy
								if nx >= 0 && nx < BoardSize && ny >= 0 && ny < BoardSize && b.Grid[ny][nx] == CellEmpty {
									b.Grid[ny][nx] = CellMiss
								}
							}
						}
					}
					return "SUNK", sunkCoords, nil
				}
				return "HIT", nil, nil
			}
		}
	}
	return "HIT", nil, nil
}

func (b *ServerBoard) AllSunk() bool {
	if len(b.Ships) == 0 {
		return false
	}
	for _, s := range b.Ships {
		if !s.IsSunk() {
			return false
		}
	}
	return true
}

func (b *ServerBoard) SunkCount() int {
	c := 0
	for _, s := range b.Ships {
		if s.IsSunk() {
			c++
		}
	}
	return c
}

func (b *ServerBoard) ExportOwnShips() [][][2]int {
	if b == nil {
		return nil
	}
	out := make([][][2]int, 0, len(b.Ships))
	for _, s := range b.Ships {
		coords := make([][2]int, 0, len(s.Cells))
		for _, p := range s.Cells {
			coords = append(coords, [2]int{p.X, p.Y})
		}
		out = append(out, coords)
	}
	return out
}

// ExportRevealedCells returns ONLY MISS/HIT/SUNK cells (never leaks unhit ship positions).
func (b *ServerBoard) ExportRevealedCells() []CellSnapshot {
	if b == nil {
		return nil
	}
	out := make([]CellSnapshot, 0, 32)
	for y := 0; y < BoardSize; y++ {
		for x := 0; x < BoardSize; x++ {
			switch b.Grid[y][x] {
			case CellMiss:
				out = append(out, CellSnapshot{X: x, Y: y, State: "MISS"})
			case CellHit:
				out = append(out, CellSnapshot{X: x, Y: y, State: "HIT"})
			case CellSunk:
				out = append(out, CellSnapshot{X: x, Y: y, State: "SUNK"})
			}
		}
	}
	return out
}

func (b *ServerBoard) PickRandomValidTarget() (int, int, bool) {
	candidates := make([]Point, 0, 50)
	for y := 0; y < BoardSize; y++ {
		for x := 0; x < BoardSize; x++ {
			if b.Grid[y][x] == CellEmpty || b.Grid[y][x] == CellShip {
				candidates = append(candidates, Point{X: x, Y: y})
			}
		}
	}
	if len(candidates) == 0 {
		return 0, 0, false
	}
	pick := candidates[rand.Intn(len(candidates))]
	return pick.X, pick.Y, true
}
