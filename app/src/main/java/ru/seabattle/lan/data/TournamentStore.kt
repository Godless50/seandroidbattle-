package ru.seabattle.lan.data

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class CaptainStats(
    val name: String,
    val wins: Int,
    val losses: Int,
    val points: Int,
    val shipsSunk: Int,
    val shotsFired: Int,
    val shotsHit: Int
) {
    val games: Int get() = wins + losses
    val winRate: Int get() = if (games > 0) (wins * 100) / games else 0
    val accuracy: Int get() = if (shotsFired > 0) (shotsHit * 100) / shotsFired else 0
}

data class MatchRecord(
    val timestamp: String,
    val playerName: String,
    val opponentName: String,
    val mode: String,
    val won: Boolean,
    val mySunk: Int,
    val enemySunk: Int,
    val accuracy: Int,
    val pointsEarned: Int
)

class TournamentStore(context: Context) {

    private val prefs = context.getSharedPreferences("seabattle_tournament_v2", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_PLAYER_NAME = "player_name"
        private const val KEY_PLAYER_TOKEN = "player_token_uuid"
        private const val KEY_SOUND_ENABLED = "sound_enabled"
        private const val KEY_STATS = "captain_stats_json"
        private const val KEY_HISTORY = "match_history_json"
    }

    fun getPlayerToken(): String {
        val existing = prefs.getString(KEY_PLAYER_TOKEN, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_PLAYER_TOKEN, created).apply()
        return created
    }

    fun getPlayerName(): String {
        val saved = prefs.getString(KEY_PLAYER_NAME, null)?.trim()
        if (!saved.isNullOrEmpty()) return saved
        val model = Build.MODEL?.trim().orEmpty()
        return if (model.isNotEmpty()) model else "Капитан"
    }

    fun setPlayerName(name: String) {
        val clean = name.trim().take(24)
        if (clean.isNotEmpty()) {
            prefs.edit().putString(KEY_PLAYER_NAME, clean).apply()
        }
    }

    fun isSoundEnabled(): Boolean = prefs.getBoolean(KEY_SOUND_ENABLED, true)

    fun setSoundEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SOUND_ENABLED, enabled).apply()
    }

    fun recordMatch(
        myName: String,
        opponentName: String,
        mode: String,
        won: Boolean,
        myShipsSunkByEnemy: Int,
        enemyShipsSunkByMe: Int,
        myShotsFired: Int,
        myShotsHit: Int,
        enemyShotsFired: Int,
        enemyShotsHit: Int
    ): Int {
        val myAcc = if (myShotsFired > 0) (myShotsHit * 100) / myShotsFired else 0
        val enemyAcc = if (enemyShotsFired > 0) (enemyShotsHit * 100) / enemyShotsFired else 0

        val myPoints = (if (won) 100 else 0) + enemyShipsSunkByMe * 10 + (if (myAcc >= 40) 25 else 0)
        val enemyPoints = (if (!won) 100 else 0) + myShipsSunkByEnemy * 10 + (if (enemyAcc >= 40) 25 else 0)

        val map = loadStatsMap().toMutableMap()

        updateCaptain(map, myName, won, myPoints, enemyShipsSunkByMe, myShotsFired, myShotsHit)
        if (!opponentName.equals(myName, ignoreCase = true)) {
            updateCaptain(map, opponentName, !won, enemyPoints, myShipsSunkByEnemy, enemyShotsFired, enemyShotsHit)
        }

        saveStatsMap(map)

        val dateStr = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())
        val history = getHistory().toMutableList()
        history.add(
            0,
            MatchRecord(
                timestamp = dateStr,
                playerName = myName,
                opponentName = opponentName,
                mode = mode,
                won = won,
                mySunk = enemyShipsSunkByMe,
                enemySunk = myShipsSunkByEnemy,
                accuracy = myAcc,
                pointsEarned = myPoints
            )
        )
        while (history.size > 40) {
            history.removeAt(history.lastIndex)
        }
        saveHistory(history)
        return myPoints
    }

    private fun updateCaptain(
        map: MutableMap<String, CaptainStats>,
        rawName: String,
        won: Boolean,
        earnedPoints: Int,
        shipsSunk: Int,
        shotsFired: Int,
        shotsHit: Int
    ) {
        val key = rawName.trim().ifEmpty { "Капитан" }
        val prev = map[key]
        map[key] = CaptainStats(
            name = key,
            wins = (prev?.wins ?: 0) + if (won) 1 else 0,
            losses = (prev?.losses ?: 0) + if (won) 0 else 1,
            points = (prev?.points ?: 0) + earnedPoints,
            shipsSunk = (prev?.shipsSunk ?: 0) + shipsSunk,
            shotsFired = (prev?.shotsFired ?: 0) + shotsFired,
            shotsHit = (prev?.shotsHit ?: 0) + shotsHit
        )
    }

    fun getStandings(): List<CaptainStats> {
        return loadStatsMap().values.sortedWith(
            compareByDescending<CaptainStats> { it.points }
                .thenByDescending { it.wins }
                .thenByDescending { it.accuracy }
                .thenBy { it.name }
        )
    }

    fun getPlayerRankSummary(playerName: String): String {
        val list = getStandings()
        if (list.isEmpty()) return "Онлайн-рейтинг, локальные очки и история боёв"
        val idx = list.indexOfFirst { it.name.equals(playerName, ignoreCase = true) }
        if (idx < 0) return "Участников в локальном рейтинге: ${list.size}"
        val me = list[idx]
        return "Локальное место: #${idx + 1} • ${me.points} очк. • Побед: ${me.wins}"
    }

    fun getHistory(): List<MatchRecord> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        val result = mutableListOf<MatchRecord>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(
                    MatchRecord(
                        timestamp = o.optString("ts", ""),
                        playerName = o.optString("p1", "Капитан"),
                        opponentName = o.optString("p2", "Соперник"),
                        mode = o.optString("mode", "Бой"),
                        won = o.optBoolean("won", false),
                        mySunk = o.optInt("mySunk", 0),
                        enemySunk = o.optInt("enSunk", 0),
                        accuracy = o.optInt("acc", 0),
                        pointsEarned = o.optInt("pts", 0)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun clearAll() {
        prefs.edit()
            .remove(KEY_STATS)
            .remove(KEY_HISTORY)
            .apply()
    }

    private fun loadStatsMap(): Map<String, CaptainStats> {
        val raw = prefs.getString(KEY_STATS, null) ?: return emptyMap()
        val result = LinkedHashMap<String, CaptainStats>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val name = o.optString("name", "")
                if (name.isEmpty()) continue
                result[name] = CaptainStats(
                    name = name,
                    wins = o.optInt("wins", 0),
                    losses = o.optInt("losses", 0),
                    points = o.optInt("points", 0),
                    shipsSunk = o.optInt("sunk", 0),
                    shotsFired = o.optInt("fired", 0),
                    shotsHit = o.optInt("hit", 0)
                )
            }
        } catch (_: Exception) {
        }
        return result
    }

    private fun saveStatsMap(map: Map<String, CaptainStats>) {
        val arr = JSONArray()
        for (st in map.values) {
            val o = JSONObject()
            o.put("name", st.name)
            o.put("wins", st.wins)
            o.put("losses", st.losses)
            o.put("points", st.points)
            o.put("sunk", st.shipsSunk)
            o.put("fired", st.shotsFired)
            o.put("hit", st.shotsHit)
            arr.put(o)
        }
        prefs.edit().putString(KEY_STATS, arr.toString()).apply()
    }

    private fun saveHistory(list: List<MatchRecord>) {
        val arr = JSONArray()
        for (m in list) {
            val o = JSONObject()
            o.put("ts", m.timestamp)
            o.put("p1", m.playerName)
            o.put("p2", m.opponentName)
            o.put("mode", m.mode)
            o.put("won", m.won)
            o.put("mySunk", m.mySunk)
            o.put("enSunk", m.enemySunk)
            o.put("acc", m.accuracy)
            o.put("pts", m.pointsEarned)
            arr.put(o)
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }
}
