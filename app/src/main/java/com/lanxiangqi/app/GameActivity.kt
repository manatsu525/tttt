package com.lanxiangqi.app

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.lanxiangqi.app.model.MoveOutcome
import com.lanxiangqi.app.model.Pos
import com.lanxiangqi.app.model.Side
import com.lanxiangqi.app.model.XiangqiEngine
import com.lanxiangqi.app.net.LanClient
import com.lanxiangqi.app.net.LanProtocol
import com.lanxiangqi.app.net.LanServer
import com.lanxiangqi.app.ui.XiangqiBoardView
import org.json.JSONObject

class GameActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_IS_HOST = "extra_is_host"
        const val EXTRA_ROOM_NAME = "extra_room_name"
        const val EXTRA_HOST_IP = "extra_host_ip"
        const val EXTRA_PORT = "extra_port"
    }

    private lateinit var tvRoomTitle: TextView
    private lateinit var tvConnectionInfo: TextView
    private lateinit var btnLeaveRoom: MaterialButton

    private lateinit var panelLobby: MaterialCardView
    private lateinit var tvSideAssignment: TextView
    private lateinit var btnPickRed: MaterialButton
    private lateinit var btnPickBlack: MaterialButton
    private lateinit var btnSwapSide: MaterialButton
    private lateinit var btnStartGame: MaterialButton
    private lateinit var tvWaitingStart: TextView

    private lateinit var panelGame: LinearLayout
    private lateinit var tvTurnStatus: TextView
    private lateinit var tvAlertStatus: TextView
    private lateinit var boardView: XiangqiBoardView
    private lateinit var btnResign: MaterialButton
    private lateinit var btnRematch: MaterialButton
    private lateinit var btnUndo: MaterialButton

    /** 我方发出的、尚未得到答复的悔棋请求（目标步数），null 表示没有 */
    private var pendingUndoTarget: Int? = null
    private var undoDialog: AlertDialog? = null

    private var isHost = false
    private var roomName = "局域网象棋房"
    private var hostIpArg = ""
    private var portArg = LanProtocol.TCP_PORT

    private var server: LanServer? = null
    private var client: LanClient? = null

    private var hostSide: Side = Side.RED
    private var guestConnected = false
    private var gameStarted = false

    private val engine = XiangqiEngine()
    private var selectedPos: Pos? = null
    private var legalMoves: List<Pos> = emptyList()

    private val mySide: Side
        get() = if (isHost) hostSide else hostSide.opposite()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_game)

        isHost = intent.getBooleanExtra(EXTRA_IS_HOST, false)
        roomName = intent.getStringExtra(EXTRA_ROOM_NAME) ?: "局域网象棋房"
        hostIpArg = intent.getStringExtra(EXTRA_HOST_IP) ?: ""
        portArg = intent.getIntExtra(EXTRA_PORT, LanProtocol.TCP_PORT)

        bindViews()
        setupListeners()
        updateLobbyUi()

        if (isHost) {
            startAsHost()
        } else {
            startAsGuest()
        }
    }

    private fun bindViews() {
        tvRoomTitle = findViewById(R.id.tvRoomTitle)
        tvConnectionInfo = findViewById(R.id.tvConnectionInfo)
        btnLeaveRoom = findViewById(R.id.btnLeaveRoom)

        panelLobby = findViewById(R.id.panelLobby)
        tvSideAssignment = findViewById(R.id.tvSideAssignment)
        btnPickRed = findViewById(R.id.btnPickRed)
        btnPickBlack = findViewById(R.id.btnPickBlack)
        btnSwapSide = findViewById(R.id.btnSwapSide)
        btnStartGame = findViewById(R.id.btnStartGame)
        tvWaitingStart = findViewById(R.id.tvWaitingStart)

        panelGame = findViewById(R.id.panelGame)
        tvTurnStatus = findViewById(R.id.tvTurnStatus)
        tvAlertStatus = findViewById(R.id.tvAlertStatus)
        boardView = findViewById(R.id.boardView)
        btnResign = findViewById(R.id.btnResign)
        btnRematch = findViewById(R.id.btnRematch)
        btnUndo = findViewById(R.id.btnUndo)

        tvRoomTitle.text = roomName
    }

    private fun setupListeners() {
        btnLeaveRoom.setOnClickListener { finish() }

        btnPickRed.setOnClickListener { chooseSide(Side.RED) }
        btnPickBlack.setOnClickListener { chooseSide(Side.BLACK) }
        btnSwapSide.setOnClickListener { swapSides() }

        btnStartGame.setOnClickListener {
            if (!isHost) return@setOnClickListener
            if (!guestConnected) {
                Toast.makeText(this, "请等待另一位玩家加入房间", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            beginGame()
            sendPeer(LanProtocol.startGame())
        }

        boardView.onSquareTapped = { pos -> handleSquareTap(pos) }

        btnResign.setOnClickListener {
            if (!gameStarted || engine.isGameOver) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("确认认输")
                .setMessage("确定要认输并结束本局吗？")
                .setPositiveButton("确定") { _, _ ->
                    engine.resign(mySide)
                    sendPeer(LanProtocol.resign(mySide))
                    selectedPos = null
                    legalMoves = emptyList()
                    updateGameUi(null)
                }
                .setNegativeButton("取消", null)
                .show()
        }

        btnUndo.setOnClickListener { requestUndo() }

        btnRematch.setOnClickListener {
            resetToLobby()
            sendPeer(LanProtocol.rematch())
        }
    }

    private fun startAsHost() {
        tvConnectionInfo.text = "正在启动主机..."
        server = LanServer(roomName, object : LanServer.Listener {
            override fun onServerStarted(ip: String?, port: Int) {
                runOnUiThread {
                    val ipText = ip ?: "未知IP（请检查Wi-Fi/热点）"
                    tvConnectionInfo.text = "主机 IP: $ipText  |  等待对手加入..."
                }
            }

            override fun onClientConnected() {
                runOnUiThread {
                    guestConnected = true
                    tvConnectionInfo.text = "对手已加入房间"
                    syncRoomStateToGuest()
                    updateLobbyUi()
                }
            }

            override fun onMessageReceived(json: String) {
                runOnUiThread { handlePeerMessage(json) }
            }

            override fun onClientDisconnected(reason: String) {
                runOnUiThread {
                    clearUndoState()
                    guestConnected = false
                    gameStarted = false
                    engine.reset()
                    selectedPos = null
                    legalMoves = emptyList()
                    tvConnectionInfo.text = "$reason，等待重新连接..."
                    updateLobbyUi()
                }
            }

            override fun onError(message: String) {
                runOnUiThread {
                    Toast.makeText(this@GameActivity, message, Toast.LENGTH_LONG).show()
                }
            }
        })
        server?.start()
    }

    private fun startAsGuest() {
        tvConnectionInfo.text = "正在连接主机 $hostIpArg ..."
        client = LanClient(object : LanClient.Listener {
            override fun onConnected() {
                runOnUiThread {
                    guestConnected = true
                    tvConnectionInfo.text = "已连接到主机 ($hostIpArg)"
                    updateLobbyUi()
                }
            }

            override fun onMessageReceived(json: String) {
                runOnUiThread { handlePeerMessage(json) }
            }

            override fun onDisconnected(reason: String) {
                runOnUiThread {
                    Toast.makeText(this@GameActivity, reason, Toast.LENGTH_LONG).show()
                    finish()
                }
            }

            override fun onError(message: String) {
                runOnUiThread {
                    Toast.makeText(this@GameActivity, message, Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        })
        client?.connect(hostIpArg, portArg)
    }

    private fun chooseSide(desired: Side) {
        if (gameStarted) return
        if (isHost) {
            hostSide = desired
            syncRoomStateToGuest()
            updateLobbyUi()
        } else {
            sendPeer(LanProtocol.selectSide(desired))
        }
    }

    private fun swapSides() {
        if (gameStarted) return
        if (isHost) {
            hostSide = hostSide.opposite()
            syncRoomStateToGuest()
            updateLobbyUi()
        } else {
            sendPeer(LanProtocol.swapSides())
        }
    }

    private fun syncRoomStateToGuest() {
        if (isHost && guestConnected) {
            sendPeer(LanProtocol.roomState(roomName, hostSide, guestConnected, gameStarted))
        }
    }

    private fun sendPeer(json: String) {
        if (isHost) {
            server?.send(json)
        } else {
            client?.send(json)
        }
    }

    private fun handlePeerMessage(raw: String) {
        val obj = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }
        when (obj.optString("type")) {
            LanProtocol.TYPE_HELLO -> {
                if (isHost) syncRoomStateToGuest()
            }

            LanProtocol.TYPE_ROOM_STATE -> {
                if (!isHost) {
                    roomName = obj.optString("roomName", roomName)
                    tvRoomTitle.text = roomName
                    hostSide = runCatching { Side.valueOf(obj.optString("hostSide")) }
                        .getOrDefault(Side.RED)
                    guestConnected = obj.optBoolean("guestConnected", true)
                    val started = obj.optBoolean("gameStarted", false)
                    if (started && !gameStarted) {
                        beginGame()
                    } else {
                        updateLobbyUi()
                    }
                }
            }

            LanProtocol.TYPE_SELECT_SIDE -> {
                if (isHost && !gameStarted) {
                    val guestDesired = runCatching { Side.valueOf(obj.optString("side")) }
                        .getOrDefault(Side.BLACK)
                    hostSide = guestDesired.opposite()
                    syncRoomStateToGuest()
                    updateLobbyUi()
                }
            }

            LanProtocol.TYPE_SWAP_SIDES -> {
                if (isHost && !gameStarted) {
                    hostSide = hostSide.opposite()
                    syncRoomStateToGuest()
                    updateLobbyUi()
                }
            }

            LanProtocol.TYPE_START_GAME -> {
                if (!gameStarted) {
                    beginGame()
                }
            }

            LanProtocol.TYPE_MOVE -> {
                val from = Pos(obj.optInt("fromRow"), obj.optInt("fromCol"))
                val to = Pos(obj.optInt("toRow"), obj.optInt("toCol"))
                val outcome = engine.makeMove(from, to)
                selectedPos = null
                legalMoves = emptyList()
                updateGameUi(outcome)
            }

            LanProtocol.TYPE_RESIGN -> {
                val side = runCatching { Side.valueOf(obj.optString("side")) }
                    .getOrDefault(mySide.opposite())
                engine.resign(side)
                selectedPos = null
                legalMoves = emptyList()
                updateGameUi(null)
            }

            LanProtocol.TYPE_UNDO_REQUEST -> {
                val target = obj.optInt("target", -1)
                val side = runCatching { Side.valueOf(obj.optString("side")) }
                    .getOrDefault(mySide.opposite())
                onUndoRequested(side, target)
            }

            LanProtocol.TYPE_UNDO_RESPONSE -> {
                val target = obj.optInt("target", -1)
                val accepted = obj.optBoolean("accepted", false)
                if (pendingUndoTarget == null) return
                pendingUndoTarget = null
                if (accepted && engine.undoTo(target)) {
                    selectedPos = null
                    legalMoves = emptyList()
                    Toast.makeText(this, "对方同意悔棋", Toast.LENGTH_SHORT).show()
                    updateGameUi(null, announceEnd = false)
                } else {
                    Toast.makeText(this, "对方拒绝了悔棋", Toast.LENGTH_SHORT).show()
                    updateGameUi(null, announceEnd = false)
                }
            }

            LanProtocol.TYPE_REMATCH -> {
                resetToLobby()
                Toast.makeText(this, "对方发起了新的一局，可重新选择红黑方", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun requestUndo() {
        if (!gameStarted) return
        if (pendingUndoTarget != null) {
            Toast.makeText(this, "已发出悔棋请求，等待对方答复", Toast.LENGTH_SHORT).show()
            return
        }
        val target = engine.undoTargetFor(mySide)
        if (target == null) {
            Toast.makeText(this, "当前没有可悔的棋", Toast.LENGTH_SHORT).show()
            return
        }
        val steps = engine.moveCount - target
        AlertDialog.Builder(this)
            .setTitle("请求悔棋")
            .setMessage("将撤回 $steps 步（回到你上一步走之前），需要对方同意。确定发送请求？")
            .setPositiveButton("发送") { _, _ ->
                pendingUndoTarget = target
                selectedPos = null
                legalMoves = emptyList()
                sendPeer(LanProtocol.undoRequest(mySide, target))
                updateGameUi(null, announceEnd = false)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun onUndoRequested(requester: Side, target: Int) {
        if (!gameStarted || engine.endedByResign || target < 0 || target >= engine.moveCount) {
            sendPeer(LanProtocol.undoResponse(false, target))
            return
        }
        // 双方同时发起悔棋：由房主一方的请求优先，客机自动取消自己的请求
        if (pendingUndoTarget != null) {
            if (isHost) {
                sendPeer(LanProtocol.undoResponse(false, target))
                return
            } else {
                pendingUndoTarget = null
            }
        }
        val steps = engine.moveCount - target
        undoDialog?.dismiss()
        undoDialog = AlertDialog.Builder(this)
            .setTitle("对方请求悔棋")
            .setMessage("${requester.label()}请求撤回 $steps 步，是否同意？")
            .setCancelable(false)
            .setPositiveButton("同意") { _, _ ->
                if (engine.undoTo(target)) {
                    sendPeer(LanProtocol.undoResponse(true, target))
                    selectedPos = null
                    legalMoves = emptyList()
                    updateGameUi(null, announceEnd = false)
                } else {
                    sendPeer(LanProtocol.undoResponse(false, target))
                }
            }
            .setNegativeButton("拒绝") { _, _ ->
                sendPeer(LanProtocol.undoResponse(false, target))
            }
            .show()
    }

    private fun clearUndoState() {
        pendingUndoTarget = null
        undoDialog?.dismiss()
        undoDialog = null
    }

    private fun beginGame() {
        clearUndoState()
        gameStarted = true
        engine.reset()
        selectedPos = null
        legalMoves = emptyList()
        panelLobby.visibility = View.GONE
        panelGame.visibility = View.VISIBLE
        updateGameUi(null)
    }

    private fun resetToLobby() {
        clearUndoState()
        gameStarted = false
        engine.reset()
        selectedPos = null
        legalMoves = emptyList()
        panelGame.visibility = View.GONE
        panelLobby.visibility = View.VISIBLE
        updateLobbyUi()
    }

    private fun updateLobbyUi() {
        panelLobby.visibility = if (gameStarted) View.GONE else View.VISIBLE
        panelGame.visibility = if (gameStarted) View.VISIBLE else View.GONE

        val guestSide = hostSide.opposite()
        val myRole = if (isHost) "房主" else "客机"
        tvSideAssignment.text =
            "房主：${hostSide.label()}  |  客机：${guestSide.label()}\n当前你（$myRole）执：${mySide.label()}"

        if (isHost) {
            btnStartGame.visibility = View.VISIBLE
            btnStartGame.isEnabled = guestConnected
            tvWaitingStart.visibility = View.GONE
        } else {
            btnStartGame.visibility = View.GONE
            tvWaitingStart.visibility = View.VISIBLE
        }
    }

    private fun handleSquareTap(pos: Pos) {
        if (!gameStarted || engine.isGameOver) return
        if (pendingUndoTarget != null) {
            Toast.makeText(this, "正在等待对方答复悔棋请求", Toast.LENGTH_SHORT).show()
            return
        }
        if (engine.currentTurn != mySide) {
            Toast.makeText(this, "当前是${engine.currentTurn.label()}回合，请等待对手落子", Toast.LENGTH_SHORT).show()
            return
        }

        val currentSelected = selectedPos
        if (currentSelected != null && pos in legalMoves) {
            val outcome = engine.makeMove(currentSelected, pos)
            if (outcome != null) {
                sendPeer(LanProtocol.move(currentSelected.row, currentSelected.col, pos.row, pos.col))
                selectedPos = null
                legalMoves = emptyList()
                updateGameUi(outcome)
            }
            return
        }

        val tappedPiece = engine.getPiece(pos)
        if (tappedPiece != null && tappedPiece.side == mySide) {
            if (currentSelected == pos) {
                selectedPos = null
                legalMoves = emptyList()
            } else {
                selectedPos = pos
                legalMoves = engine.getLegalMoves(pos)
            }
            refreshBoard()
        } else {
            selectedPos = null
            legalMoves = emptyList()
            refreshBoard()
        }
    }

    private fun updateGameUi(outcome: MoveOutcome?, announceEnd: Boolean = true) {
        refreshBoard()

        val canUndo = engine.undoTargetFor(mySide) != null
        btnUndo.isEnabled = canUndo && pendingUndoTarget == null
        btnUndo.text = if (pendingUndoTarget != null) "等待对方同意…" else "悔棋"

        if (engine.isGameOver) {
            val winnerLabel = engine.winner?.label() ?: ""
            val reason = engine.endReason ?: "对局结束"
            tvTurnStatus.text = "对局结束：$winnerLabel 获胜"
            tvAlertStatus.text = reason
            btnResign.visibility = View.GONE
            btnRematch.visibility = View.VISIBLE
            btnUndo.visibility = if (canUndo) View.VISIBLE else View.GONE

            if (announceEnd) {
                AlertDialog.Builder(this)
                    .setTitle("对局结束")
                    .setMessage("$reason！$winnerLabel 获胜。")
                    .setPositiveButton("确定", null)
                    .show()
            }
            return
        }

        btnResign.visibility = View.VISIBLE
        btnRematch.visibility = View.GONE
        btnUndo.visibility = View.VISIBLE

        val turnOwner = if (engine.currentTurn == mySide) "你的回合" else "对手回合"
        tvTurnStatus.text = "当前：${engine.currentTurn.label()}（$turnOwner）· 不限步时"

        if (outcome?.isCheck == true || engine.checkedSide != null) {
            tvAlertStatus.text = "将军！"
        } else {
            tvAlertStatus.text = ""
        }
    }

    private fun refreshBoard() {
        boardView.updateState(
            engine = engine,
            flipBoard = (mySide == Side.BLACK),
            selectedPos = selectedPos,
            legalMoves = legalMoves
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        undoDialog?.dismiss()
        server?.stop()
        client?.disconnect()
    }
}
