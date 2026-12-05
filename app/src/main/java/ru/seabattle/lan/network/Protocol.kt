package ru.seabattle.lan.network

import org.json.JSONArray
import org.json.JSONObject
import ru.seabattle.lan.model.ShotOutcome

sealed class NetMessage {
    data class Hello(val name: String) : NetMessage()
    object Ready : NetMessage()
    data class Shot(val x: Int, val y: Int) : NetMessage()
    data class ShotResult(
        val x: Int,
        val y: Int,
        val outcome: ShotOutcome,
        val sunkCells: List<Pair<Int, Int>> = emptyList()
    ) : NetMessage()
    object Rematch : NetMessage()
    object Disconnect : NetMessage()
}

object Protocol {
    fun encode(message: NetMessage): String {
        val obj = JSONObject()
        when (message) {
            is NetMessage.Hello -> {
                obj.put("type", "HELLO")
                obj.put("name", message.name)
            }
            NetMessage.Ready -> {
                obj.put("type", "READY")
            }
            is NetMessage.Shot -> {
                obj.put("type", "SHOT")
                obj.put("x", message.x)
                obj.put("y", message.y)
            }
            is NetMessage.ShotResult -> {
                obj.put("type", "RESULT")
                obj.put("x", message.x)
                obj.put("y", message.y)
                obj.put("outcome", message.outcome.name)
                val arr = JSONArray()
                for ((cx, cy) in message.sunkCells) {
                    val pair = JSONArray()
                    pair.put(cx)
                    pair.put(cy)
                    arr.put(pair)
                }
                obj.put("sunk", arr)
            }
            NetMessage.Rematch -> {
                obj.put("type", "REMATCH")
            }
            NetMessage.Disconnect -> {
                obj.put("type", "DISCONNECT")
            }
        }
        return obj.toString()
    }

    fun decode(raw: String): NetMessage? {
        return try {
            val obj = JSONObject(raw)
            when (obj.optString("type")) {
                "HELLO" -> NetMessage.Hello(obj.optString("name", "Соперник"))
                "READY" -> NetMessage.Ready
                "SHOT" -> NetMessage.Shot(obj.getInt("x"), obj.getInt("y"))
                "RESULT" -> {
                    val x = obj.getInt("x")
                    val y = obj.getInt("y")
                    val outcome = ShotOutcome.valueOf(obj.getString("outcome"))
                    val sunkList = mutableListOf<Pair<Int, Int>>()
                    val arr = obj.optJSONArray("sunk")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val pair = arr.getJSONArray(i)
                            sunkList.add(Pair(pair.getInt(0), pair.getInt(1)))
                        }
                    }
                    NetMessage.ShotResult(x, y, outcome, sunkList)
                }
                "REMATCH" -> NetMessage.Rematch
                "DISCONNECT" -> NetMessage.Disconnect
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }
}
