package ru.seabattle.lan.model

import kotlin.random.Random

enum class CellState {
    EMPTY,
    SHIP,
    MISS,
    HIT,
    SUNK
}

enum class ShotOutcome {
    MISS,
    HIT,
    SUNK,
    ALREADY_SHOT
}

data class Ship(
    val id: Int,
    val cells: List<Pair<Int, Int>>,
    val hits: MutableSet<Pair<Int, Int>> = mutableSetOf()
) {
    fun isSunk(): Boolean = hits.size >= cells.size
}

class Board {
    companion object {
        const val SIZE = 10
        val STANDARD_FLEET = listOf(4, 3, 3, 2, 2, 2, 1, 1, 1, 1)
    }

    val grid: Array<Array<CellState>> = Array(SIZE) { Array(SIZE) { CellState.EMPTY } }
    val ships: MutableList<Ship> = mutableListOf()
    var lastShot: Pair<Int, Int>? = null
    var sunkEnemyShipsCount: Int = 0

    fun clear() {
        for (y in 0 until SIZE) {
            for (x in 0 until SIZE) {
                grid[y][x] = CellState.EMPTY
            }
        }
        ships.clear()
        lastShot = null
        sunkEnemyShipsCount = 0
    }

    fun restoreFromSync(
        ownShips: List<List<Pair<Int, Int>>>,
        cells: List<Triple<Int, Int, CellState>>,
        enemySunkCount: Int = 0
    ) {
        clear()
        for (shipCells in ownShips) {
            for ((x, y) in shipCells) {
                if (isInBounds(x, y)) {
                    grid[y][x] = CellState.SHIP
                }
            }
            ships.add(Ship(ships.size + 1, shipCells))
        }
        for ((x, y, state) in cells) {
            if (!isInBounds(x, y)) continue
            grid[y][x] = state
            if (state == CellState.HIT || state == CellState.SUNK) {
                val hitShip = ships.firstOrNull { it.cells.contains(Pair(x, y)) }
                hitShip?.hits?.add(Pair(x, y))
            }
        }
        sunkEnemyShipsCount = enemySunkCount
    }

    fun isInBounds(x: Int, y: Int): Boolean = x in 0 until SIZE && y in 0 until SIZE

    fun canPlaceShip(startX: Int, startY: Int, length: Int, horizontal: Boolean): Boolean {
        val cells = getShipCells(startX, startY, length, horizontal)
        for ((x, y) in cells) {
            if (!isInBounds(x, y)) return false
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (isInBounds(nx, ny) && grid[ny][nx] == CellState.SHIP) {
                        return false
                    }
                }
            }
        }
        return true
    }

    fun getShipCells(startX: Int, startY: Int, length: Int, horizontal: Boolean): List<Pair<Int, Int>> {
        return List(length) { i ->
            if (horizontal) Pair(startX + i, startY) else Pair(startX, startY + i)
        }
    }

    fun placeShip(startX: Int, startY: Int, length: Int, horizontal: Boolean): Boolean {
        if (!canPlaceShip(startX, startY, length, horizontal)) return false
        val cells = getShipCells(startX, startY, length, horizontal)
        for ((x, y) in cells) {
            grid[y][x] = CellState.SHIP
        }
        ships.add(Ship(ships.size + 1, cells))
        return true
    }

    fun randomizeFleet() {
        repeat(50) {
            clear()
            var allPlaced = true
            for (length in STANDARD_FLEET) {
                var placed = false
                for (attempt in 0 until 200) {
                    val horizontal = Random.nextBoolean()
                    val x = Random.nextInt(SIZE)
                    val y = Random.nextInt(SIZE)
                    if (placeShip(x, y, length, horizontal)) {
                        placed = true
                        break
                    }
                }
                if (!placed) {
                    allPlaced = false
                    break
                }
            }
            if (allPlaced) return
        }
    }

    fun receiveShot(x: Int, y: Int): Pair<ShotOutcome, List<Pair<Int, Int>>> {
        if (!isInBounds(x, y)) return Pair(ShotOutcome.ALREADY_SHOT, emptyList())
        val current = grid[y][x]
        if (current == CellState.MISS || current == CellState.HIT || current == CellState.SUNK) {
            return Pair(ShotOutcome.ALREADY_SHOT, emptyList())
        }
        lastShot = Pair(x, y)
        if (current == CellState.EMPTY) {
            grid[y][x] = CellState.MISS
            return Pair(ShotOutcome.MISS, emptyList())
        }

        grid[y][x] = CellState.HIT
        val hitShip = ships.firstOrNull { it.cells.contains(Pair(x, y)) }
        if (hitShip != null) {
            hitShip.hits.add(Pair(x, y))
            if (hitShip.isSunk()) {
                for ((sx, sy) in hitShip.cells) {
                    grid[sy][sx] = CellState.SUNK
                }
                markSurroundingAsMiss(hitShip.cells)
                return Pair(ShotOutcome.SUNK, hitShip.cells)
            }
        }
        return Pair(ShotOutcome.HIT, emptyList())
    }

    fun applyRemoteShotResult(
        x: Int,
        y: Int,
        status: ShotOutcome,
        sunkCells: List<Pair<Int, Int>>
    ) {
        if (!isInBounds(x, y)) return
        lastShot = Pair(x, y)
        when (status) {
            ShotOutcome.MISS -> grid[y][x] = CellState.MISS
            ShotOutcome.HIT -> grid[y][x] = CellState.HIT
            ShotOutcome.SUNK -> {
                sunkEnemyShipsCount++
                val cellsToMark = if (sunkCells.isNotEmpty()) sunkCells else listOf(Pair(x, y))
                for ((sx, sy) in cellsToMark) {
                    if (isInBounds(sx, sy)) {
                        grid[sy][sx] = CellState.SUNK
                    }
                }
                markSurroundingAsMiss(cellsToMark)
            }
            ShotOutcome.ALREADY_SHOT -> Unit
        }
    }

    private fun markSurroundingAsMiss(shipCells: List<Pair<Int, Int>>) {
        for ((sx, sy) in shipCells) {
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val nx = sx + dx
                    val ny = sy + dy
                    if (isInBounds(nx, ny) && grid[ny][nx] == CellState.EMPTY) {
                        grid[ny][nx] = CellState.MISS
                    }
                }
            }
        }
    }

    fun isFleetComplete(): Boolean = ships.size == STANDARD_FLEET.size
    fun remainingOwnShips(): Int = ships.count { !it.isSunk() }
    fun sunkOwnShips(): Int = ships.count { it.isSunk() }
    fun allOwnShipsSunk(): Boolean = ships.isNotEmpty() && ships.all { it.isSunk() }

    fun canShootAt(x: Int, y: Int): Boolean {
        if (!isInBounds(x, y)) return false
        return grid[y][x] == CellState.EMPTY
    }
}
