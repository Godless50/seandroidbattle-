package ru.seabattle.lan.network

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import ru.seabattle.lan.data.CaptainStats
import ru.seabattle.lan.model.CellState
import ru.seabattle.lan.model.Ship
import ru.seabattle.lan.model.ShotOutcome
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class OnlineSyncState(
    val roomId: String,
    val phase: String,
    val opponentName: String,
    val myReady: Boolean,
    val opponentReady: Boolean,
    val yourTurn: Boolean,
    val turnSeconds: Int,
    val myShips: List<List<Pair<Int, Int>>>,
    val myCells: List<Triple<Int, Int, CellState>>,
    val enemyCells: List<Triple<Int, Int, CellState>>,
    val enemySunkCount: Int
)

data class GlobalLeaderboardData(
    val season: String,
    val players: List<CaptainStats>
)

interface OnlineListener {
    fun onOnlineConnected(onlineCount: Int, queueCount: Int)
    fun onOnlineStats(onlineCount: Int, queueCount: Int)
    fun onQueueJoined(queueCount: Int)
    fun onQueueLeft()
    fun onRoomCreated(code: String)
    fun onMatchFound(roomId: String, opponentName: String, yourTurn: Boolean)
    fun onStateSync(state: OnlineSyncState)
    fun onOpponentReady()
    fun onBattleStart(yourTurn: Boolean, turnSeconds: Int)
    fun onOnlineShotEvent(
        isMyShot: Boolean,
        x: Int,
        y: Int,
        outcome: ShotOutcome,
        sunkCells: List<Pair<Int, Int>>,
        nextTurnIsYou: Boolean,
        turnSeconds: Int,
        isAuto: Boolean
    )
    fun onOpponentEmote(emoteId: Int, senderName: String)
    fun onOnlineGameOver(
        won: Boolean,
        reason: String,
        earnedPoints: Int,
        mySunkCount: Int,
        enemySunkCount: Int,
        accuracy: Int
    )
    fun onOpponentConnectionState(connected: Boolean, waitSeconds: Int)
    fun onOnlineRematchOffer()
    fun onOnlineRematchStart(opponentName: String)
    fun onOnlineError(message: String)
    fun onOnlineDisconnected(reason: String)
}

class OnlineClient(private val listener: OnlineListener) {

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private val manualClose = AtomicBoolean(false)
    @Volatile
    var isConnected: Boolean = false
        private set

    fun connect(token: String, playerName: String) {
        disconnect()
        manualClose.set(false)
        val request = Request.Builder()
            .url(EndpointVault.wsEndpoint())
            .build()

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                isConnected = true
                val hello = JSONObject().apply {
                    put("type", "HELLO")
                    put("token", token)
                    put("name", playerName)
                    put("appKey", EndpointVault.clientKey())
                }
                ws.send(hello.toString())
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleServerPayload(text)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                isConnected = false
                if (!manualClose.get()) {
                    listener.onOnlineDisconnected(if (reason.isNotBlank()) reason else "Соединение с сервером закрыто")
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                if (!manualClose.get()) {
                    listener.onOnlineDisconnected("Нет связи с сервером. Проверьте интернет.")
                }
            }
        })
    }

    fun updateName(name: String) {
        sendJson(JSONObject().put("type", "SET_NAME").put("name", name))
    }

    fun joinQuickQueue() {
        sendJson(JSONObject().put("type", "QUICK_JOIN"))
    }

    fun leaveQuickQueue() {
        sendJson(JSONObject().put("type", "QUICK_CANCEL"))
    }

    fun createPrivateRoom(code: String, password: String) {
        sendJson(
            JSONObject()
                .put("type", "ROOM_CREATE")
                .put("code", code.trim().uppercase())
                .put("password", password)
        )
    }

    fun joinPrivateRoom(code: String, password: String) {
        sendJson(
            JSONObject()
                .put("type", "ROOM_JOIN")
                .put("code", code.trim().uppercase())
                .put("password", password)
        )
    }

    fun leaveRoomOrMatch() {
        sendJson(JSONObject().put("type", "LEAVE"))
    }

    fun submitFleet(ships: List<Ship>) {
        val arr = JSONArray()
        for (ship in ships) {
            val sArr = JSONArray()
            for ((cx, cy) in ship.cells) {
                val cell = JSONArray()
                cell.put(cx)
                cell.put(cy)
                sArr.put(cell)
            }
            arr.put(sArr)
        }
        sendJson(JSONObject().put("type", "SUBMIT_FLEET").put("ships", arr))
    }

    fun fireShot(x: Int, y: Int) {
        sendJson(JSONObject().put("type", "SHOT").put("x", x).put("y", y))
    }

    fun sendEmote(emoteId: Int) {
        sendJson(JSONObject().put("type", "EMOTE").put("emoteId", emoteId))
    }

    fun requestRematch() {
        sendJson(JSONObject().put("type", "REMATCH"))
    }

    fun fetchGlobalLeaderboard(onResult: (GlobalLeaderboardData?, String?) -> Unit) {
        Thread {
            try {
                val req = Request.Builder()
                    .url(EndpointVault.leaderboardEndpoint())
                    .header("X-Client-Key", EndpointVault.clientKey())
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        onResult(null, "Сервер вернул код ${resp.code}")
                        return@Thread
                    }
                    val body = resp.body?.string()?.trim() ?: "[]"
                    val list = mutableListOf<CaptainStats>()
                    var season = ""
                    val arr = if (body.startsWith("{")) {
                        val root = JSONObject(body)
                        season = root.optString("season", "")
                        root.optJSONArray("players") ?: JSONArray()
                    } else {
                        JSONArray(body)
                    }
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        list.add(
                            CaptainStats(
                                name = o.optString("name", "Капитан"),
                                wins = o.optInt("wins", 0),
                                losses = o.optInt("losses", 0),
                                points = o.optInt("points", 0),
                                shipsSunk = o.optInt("shipsSunk", 0),
                                shotsFired = o.optInt("shotsFired", 0),
                                shotsHit = o.optInt("shotsHit", 0)
                            )
                        )
                    }
                    onResult(GlobalLeaderboardData(season, list), null)
                }
            } catch (_: Exception) {
                onResult(null, "Не удалось загрузить онлайн-рейтинг")
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun disconnect() {
        manualClose.set(true)
        isConnected = false
        try {
            webSocket?.close(1000, "bye")
        } catch (_: Exception) {
        }
        webSocket = null
    }

    private fun sendJson(obj: JSONObject) {
        val ws = webSocket
        if (ws == null || !isConnected) {
            listener.onOnlineError("Нет подключения к серверу")
            return
        }
        ws.send(obj.toString())
    }

    private fun parseCells(arr: JSONArray?): List<Triple<Int, Int, CellState>> {
        if (arr == null) return emptyList()
        val out = mutableListOf<Triple<Int, Int, CellState>>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val st = when (c.optString("state")) {
                "MISS" -> CellState.MISS
                "HIT" -> CellState.HIT
                "SUNK" -> CellState.SUNK
                else -> CellState.EMPTY
            }
            out.add(Triple(c.optInt("x", 0), c.optInt("y", 0), st))
        }
        return out
    }

    private fun parseShips(arr: JSONArray?): List<List<Pair<Int, Int>>> {
        if (arr == null) return emptyList()
        val out = mutableListOf<List<Pair<Int, Int>>>()
        for (i in 0 until arr.length()) {
            val sArr = arr.getJSONArray(i)
            val cells = mutableListOf<Pair<Int, Int>>()
            for (j in 0 until sArr.length()) {
                val p = sArr.getJSONArray(j)
                cells.add(Pair(p.getInt(0), p.getInt(1)))
            }
            out.add(cells)
        }
        return out
    }

    private fun handleServerPayload(raw: String) {
        try {
            val obj = JSONObject(raw)
            when (obj.optString("type")) {
                "WELCOME" -> listener.onOnlineConnected(
                    obj.optInt("online", 1),
                    obj.optInt("inQueue", 0)
                )
                "STATS" -> listener.onOnlineStats(
                    obj.optInt("online", 1),
                    obj.optInt("inQueue", 0)
                )
                "QUEUE_JOINED" -> listener.onQueueJoined(obj.optInt("inQueue", 1))
                "QUEUE_LEFT" -> listener.onQueueLeft()
                "ROOM_CREATED" -> listener.onRoomCreated(obj.optString("code", ""))
                "MATCH_FOUND" -> listener.onMatchFound(
                    obj.optString("roomId", ""),
                    obj.optString("opponentName", "Соперник"),
                    obj.optBoolean("yourTurn", false)
                )
                "STATE_SYNC" -> listener.onStateSync(
                    OnlineSyncState(
                        roomId = obj.optString("roomId", ""),
                        phase = obj.optString("phase", "PLACEMENT"),
                        opponentName = obj.optString("opponentName", "Соперник"),
                        myReady = obj.optBoolean("myReady", false),
                        opponentReady = obj.optBoolean("opponentReady", false),
                        yourTurn = obj.optBoolean("yourTurn", false),
                        turnSeconds = obj.optInt("turnSeconds", 45),
                        myShips = parseShips(obj.optJSONArray("myShips")),
                        myCells = parseCells(obj.optJSONArray("myCells")),
                        enemyCells = parseCells(obj.optJSONArray("enemyCells")),
                        enemySunkCount = obj.optInt("enemySunkCount", 0)
                    )
                )
                "OPPONENT_READY" -> listener.onOpponentReady()
                "BATTLE_START" -> listener.onBattleStart(
                    obj.optBoolean("yourTurn", false),
                    obj.optInt("turnSeconds", 45)
                )
                "SHOT_EVENT" -> {
                    val outcome = try {
                        ShotOutcome.valueOf(obj.optString("outcome", "MISS"))
                    } catch (_: Exception) {
                        ShotOutcome.MISS
                    }
                    val sunk = mutableListOf<Pair<Int, Int>>()
                    val arr = obj.optJSONArray("sunk")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val pair = arr.getJSONArray(i)
                            sunk.add(Pair(pair.getInt(0), pair.getInt(1)))
                        }
                    }
                    listener.onOnlineShotEvent(
                        isMyShot = obj.optBoolean("isMyShot", false),
                        x = obj.optInt("x", 0),
                        y = obj.optInt("y", 0),
                        outcome = outcome,
                        sunkCells = sunk,
                        nextTurnIsYou = obj.optBoolean("nextTurnIsYou", false),
                        turnSeconds = obj.optInt("turnSeconds", 45),
                        isAuto = obj.optBoolean("isAuto", false)
                    )
                }
                "OPPONENT_EMOTE" -> listener.onOpponentEmote(
                    obj.optInt("emoteId", 1),
                    obj.optString("senderName", "Соперник")
                )
                "GAME_OVER" -> listener.onOnlineGameOver(
                    won = obj.optBoolean("won", false),
                    reason = obj.optString("reason", ""),
                    earnedPoints = obj.optInt("earnedPoints", 0),
                    mySunkCount = obj.optInt("mySunk", 0),
                    enemySunkCount = obj.optInt("enemySunk", 0),
                    accuracy = obj.optInt("accuracy", 0)
                )
                "OPPONENT_STATUS" -> listener.onOpponentConnectionState(
                    obj.optBoolean("connected", true),
                    obj.optInt("waitSeconds", 60)
                )
                "REMATCH_OFFER" -> listener.onOnlineRematchOffer()
                "REMATCH_START" -> listener.onOnlineRematchStart(obj.optString("opponentName", "Соперник"))
                "ERROR" -> listener.onOnlineError(obj.optString("message", "Ошибка сервера"))
            }
        } catch (_: Exception) {
        }
    }
}
