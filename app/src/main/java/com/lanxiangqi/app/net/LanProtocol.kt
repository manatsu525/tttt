package com.lanxiangqi.app.net

import com.lanxiangqi.app.model.Side
import org.json.JSONObject

object LanProtocol {
    const val TCP_PORT = 18888
    const val UDP_DISCOVERY_PORT = 18889
    /** 主机监听客户端主动发出的 UDP 搜索请求 */
    const val UDP_QUERY_PORT = 18891
    /** 主机的 TCP 探测端口：连上即返回房间信息后断开（广播被路由器屏蔽时的兜底） */
    const val TCP_PROBE_PORT = 18890

    const val TYPE_ROOM_ANNOUNCE = "ROOM_ANNOUNCE"
    const val TYPE_DISCOVER = "DISCOVER"
    const val TYPE_HELLO = "HELLO"
    const val TYPE_ROOM_STATE = "ROOM_STATE"
    const val TYPE_SELECT_SIDE = "SELECT_SIDE"
    const val TYPE_SWAP_SIDES = "SWAP_SIDES"
    const val TYPE_START_GAME = "START_GAME"
    const val TYPE_MOVE = "MOVE"
    const val TYPE_RESIGN = "RESIGN"
    const val TYPE_REMATCH = "REMATCH"
    const val TYPE_UNDO_REQUEST = "UNDO_REQUEST"
    const val TYPE_UNDO_RESPONSE = "UNDO_RESPONSE"

    fun roomAnnounce(roomName: String, hostIp: String, port: Int = TCP_PORT, full: Boolean = false): String {
        return JSONObject()
            .put("type", TYPE_ROOM_ANNOUNCE)
            .put("roomName", roomName)
            .put("hostIp", hostIp)
            .put("port", port)
            .put("full", full)
            .toString()
    }

    fun discover(): String = JSONObject().put("type", TYPE_DISCOVER).toString()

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

    /** 请求悔棋：target 为回退后保留的步数，side 为请求方 */
    fun undoRequest(side: Side, target: Int): String {
        return JSONObject()
            .put("type", TYPE_UNDO_REQUEST)
            .put("side", side.name)
            .put("target", target)
            .toString()
    }

    fun undoResponse(accepted: Boolean, target: Int): String {
        return JSONObject()
            .put("type", TYPE_UNDO_RESPONSE)
            .put("accepted", accepted)
            .put("target", target)
            .toString()
    }
}
