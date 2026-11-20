package com.lanxiangqi.app.net

import com.lanxiangqi.app.model.Side
import org.json.JSONObject

object LanProtocol {
    const val TCP_PORT = 18888
    const val UDP_DISCOVERY_PORT = 18889

    const val TYPE_ROOM_ANNOUNCE = "ROOM_ANNOUNCE"
    const val TYPE_HELLO = "HELLO"
    const val TYPE_ROOM_STATE = "ROOM_STATE"
    const val TYPE_SELECT_SIDE = "SELECT_SIDE"
    const val TYPE_SWAP_SIDES = "SWAP_SIDES"
    const val TYPE_START_GAME = "START_GAME"
    const val TYPE_MOVE = "MOVE"
    const val TYPE_RESIGN = "RESIGN"
    const val TYPE_REMATCH = "REMATCH"

    fun roomAnnounce(roomName: String, hostIp: String, port: Int = TCP_PORT): String {
        return JSONObject()
            .put("type", TYPE_ROOM_ANNOUNCE)
            .put("roomName", roomName)
            .put("hostIp", hostIp)
            .put("port", port)
            .toString()
    }

    fun hello(): String = JSONObject().put("type", TYPE_HELLO).toString()

    fun roomState(
        roomName: String,
        hostSide: Side,
        guestConnected: Boolean,
        gameStarted: Boolean
    ): String {
        return JSONObject()
            .put("type", TYPE_ROOM_STATE)
            .put("roomName", roomName)
            .put("hostSide", hostSide.name)
            .put("guestConnected", guestConnected)
            .put("gameStarted", gameStarted)
            .toString()
    }

    fun selectSide(desiredSide: Side): String {
        return JSONObject()
            .put("type", TYPE_SELECT_SIDE)
            .put("side", desiredSide.name)
            .toString()
    }

    fun swapSides(): String = JSONObject().put("type", TYPE_SWAP_SIDES).toString()

    fun startGame(): String = JSONObject().put("type", TYPE_START_GAME).toString()

    fun move(fromRow: Int, fromCol: Int, toRow: Int, toCol: Int): String {
        return JSONObject()
            .put("type", TYPE_MOVE)
            .put("fromRow", fromRow)
            .put("fromCol", fromCol)
            .put("toRow", toRow)
            .put("toCol", toCol)
            .toString()
    }

    fun resign(side: Side): String {
        return JSONObject()
            .put("type", TYPE_RESIGN)
            .put("side", side.name)
            .toString()
    }

    fun rematch(): String = JSONObject().put("type", TYPE_REMATCH).toString()
}
