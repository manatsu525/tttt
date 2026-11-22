package com.lanxiangqi.app

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import com.lanxiangqi.app.model.Side
import com.google.android.material.button.MaterialButton
import com.lanxiangqi.app.net.DiscoveredRoom
import com.lanxiangqi.app.net.RoomScanner
import com.lanxiangqi.app.net.LanProtocol
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var etRoomName: EditText
    private lateinit var btnCreateRoom: MaterialButton
    private lateinit var btnRefreshRooms: MaterialButton
    private lateinit var tvNoRooms: TextView
    private lateinit var containerRooms: LinearLayout
    private lateinit var etHostIp: EditText
    private lateinit var btnJoinManual: MaterialButton

    private lateinit var tvManualToggle: TextView
    private lateinit var panelManual: LinearLayout

    private val discoveredRooms = ConcurrentHashMap<String, DiscoveredRoom>()
    private val discovering = AtomicBoolean(false)
    private var scanner: RoomScanner? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val pruneRunnable = object : Runnable {
        override fun run() {
            if (!discovering.get()) return
            val now = System.currentTimeMillis()
            var changed = false
            val it = discoveredRooms.entries.iterator()
            while (it.hasNext()) {
                if (now - it.next().value.lastSeenMs > 12000L) {
                    it.remove()
                    changed = true
                }
            }
            if (changed) renderRoomList()
            mainHandler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etRoomName = findViewById(R.id.etRoomName)
        btnCreateRoom = findViewById(R.id.btnCreateRoom)
        btnRefreshRooms = findViewById(R.id.btnRefreshRooms)
        tvNoRooms = findViewById(R.id.tvNoRooms)
        containerRooms = findViewById(R.id.containerRooms)
        etHostIp = findViewById(R.id.etHostIp)
        btnJoinManual = findViewById(R.id.btnJoinManual)
        tvManualToggle = findViewById(R.id.tvManualToggle)
        panelManual = findViewById(R.id.panelManual)

        findViewById<MaterialButton>(R.id.btnSolo).setOnClickListener {
            val sides = arrayOf(Side.RED, Side.BLACK)
            AlertDialog.Builder(this)
                .setTitle("选择你的阵营")
                .setItems(arrayOf("执红 · 先手", "执黑 · 后手")) { _, choice ->
                    val game = Intent(this, GameActivity::class.java)
                        .putExtra(GameActivity.EXTRA_SOLO_SIDE, sides[choice].name)
                    startActivity(game)
                }
                .setNegativeButton("取消", null)
                .show()
        }

        tvManualToggle.setOnClickListener {
            val show = panelManual.visibility != View.VISIBLE
            panelManual.visibility = if (show) View.VISIBLE else View.GONE
            tvManualToggle.text = if (show) "收起手动输入" else "找不到房间？手动输入 IP"
        }

        btnCreateRoom.setOnClickListener {
            val roomName = etRoomName.text.toString().trim().ifEmpty { "局域网象棋房" }
            val intent = Intent(this, GameActivity::class.java).apply {
                putExtra(GameActivity.EXTRA_IS_HOST, true)
                putExtra(GameActivity.EXTRA_ROOM_NAME, roomName)
            }
            startActivity(intent)
        }

        btnRefreshRooms.setOnClickListener {
            discoveredRooms.clear()
            renderRoomList()
            stopDiscovery()
            startDiscovery()
        }

        btnJoinManual.setOnClickListener {
            val ip = etHostIp.text.toString().trim()
            if (ip.isEmpty()) {
                Toast.makeText(this, "请输入主机 IP 地址", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            joinRoom("手动加入", ip, LanProtocol.TCP_PORT)
        }
    }

    override fun onResume() {
        super.onResume()
        startDiscovery()
    }

    override fun onPause() {
        super.onPause()
        stopDiscovery()
    }

    private fun startDiscovery() {
        if (discovering.getAndSet(true)) return
        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("lan_xiangqi_discovery")?.apply {
                setReferenceCounted(true)
                acquire()
            }
        } catch (_: Exception) {
        }

        scanner = RoomScanner { room ->
            discoveredRooms[room.hostIp] = room.copy(lastSeenMs = System.currentTimeMillis())
            mainHandler.post { renderRoomList() }
        }.also { it.start() }
        renderRoomList()
        mainHandler.postDelayed(pruneRunnable, 2000L)
    }

    private fun stopDiscovery() {
        discovering.set(false)
        mainHandler.removeCallbacks(pruneRunnable)
        scanner?.stop()
        scanner = null
        try {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        } catch (_: Exception) {
        }
        multicastLock = null
    }

    private fun renderRoomList() {
        containerRooms.removeAllViews()
        val rooms = discoveredRooms.values.sortedBy { it.roomName }
        tvNoRooms.visibility = if (rooms.isEmpty()) View.VISIBLE else View.GONE
        tvNoRooms.text = "正在搜索同一 Wi-Fi 或热点下的房间…"

        for (room in rooms) {
            val btn = MaterialButton(this).apply {
                text = "${room.roomName}　·　点击加入"
                textSize = 16f
                minHeight = (56 * resources.displayMetrics.density).toInt()
                isAllCaps = false
                setOnClickListener { joinRoom(room.roomName, room.hostIp, room.port) }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 8
            }
            containerRooms.addView(btn, lp)
        }
    }

    private fun joinRoom(roomName: String, hostIp: String, port: Int) {
        val intent = Intent(this, GameActivity::class.java).apply {
            putExtra(GameActivity.EXTRA_IS_HOST, false)
            putExtra(GameActivity.EXTRA_ROOM_NAME, roomName)
            putExtra(GameActivity.EXTRA_HOST_IP, hostIp)
            putExtra(GameActivity.EXTRA_PORT, port)
        }
        startActivity(intent)
    }
}
