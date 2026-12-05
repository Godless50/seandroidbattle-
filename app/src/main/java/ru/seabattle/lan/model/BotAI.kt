package ru.seabattle.lan.model

import kotlin.random.Random

class BotAI {
    val board = Board()
    private val pendingTargets = ArrayDeque<Pair<Int, Int>>()
    private val activeShipHits = mutableListOf<Pair<Int, Int>>()

    init {
        reset()
    }

    fun reset() {
        board.randomizeFleet()
        pendingTargets.clear()
        activeShipHits.clear()
    }

    fun chooseShot(playerBoard: Board): Pair<Int, Int> {
        while (pendingTargets.isNotEmpty()) {
            val candidate = pendingTargets.removeFirst()
            if (isValidTarget(playerBoard, candidate.first, candidate.second)) {
                return candidate
            }
        }

        // Checkerboard hunt pattern first for efficiency, then any valid cell
        val preferred = mutableListOf<Pair<Int, Int>>()
        val fallback = mutableListOf<Pair<Int, Int>>()
        for (y in 0 until Board.SIZE) {
            for (x in 0 until Board.SIZE) {
                if (isValidTarget(playerBoard, x, y)) {
                    if ((x + y) % 2 == 0) preferred.add(Pair(x, y)) else fallback.add(Pair(x, y))
                }
            }
        }
        val pool = if (preferred.isNotEmpty()) preferred else fallback
        return if (pool.isNotEmpty()) pool[Random.nextInt(pool.size)] else Pair(0, 0)
    }

    fun recordOutcome(x: Int, y: Int, outcome: ShotOutcome) {
        when (outcome) {
            ShotOutcome.HIT -> {
                activeShipHits.add(Pair(x, y))
                if (activeShipHits.size >= 2) {
                    // Focus along ship axis
                    pendingTargets.clear()
                    val sameRow = activeShipHits.all { it.second == activeShipHits.first().second }
                    if (sameRow) {
                        val row = activeShipHits.first().second
                        val minX = activeShipHits.minOf { it.first }
                        val maxX = activeShipHits.maxOf { it.first }
                        pendingTargets.add(Pair(minX - 1, row))
                        pendingTargets.add(Pair(maxX + 1, row))
                    } else {
                        val col = activeShipHits.first().first
                        val minY = activeShipHits.minOf { it.second }
                        val maxY = activeShipHits.maxOf { it.second }
                        pendingTargets.add(Pair(col, minY - 1))
                        pendingTargets.add(Pair(col, maxY + 1))
                    }
                } else {
                    val dirs = listOf(Pair(1, 0), Pair(-1, 0), Pair(0, 1), Pair(0, -1)).shuffled()
                    for ((dx, dy) in dirs) {
                        pendingTargets.add(Pair(x + dx, y + dy))
                    }
                }
            }
            ShotOutcome.SUNK -> {
                activeShipHits.clear()
                pendingTargets.clear()
            }
            else -> Unit
        }
    }

    private fun isValidTarget(board: Board, x: Int, y: Int): Boolean {
        if (!board.isInBounds(x, y)) return false
        val state = board.grid[y][x]
        return state == CellState.EMPTY || state == CellState.SHIP
    }
}
