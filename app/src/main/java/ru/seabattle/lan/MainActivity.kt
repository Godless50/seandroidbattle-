package ru.seabattle.lan

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import ru.seabattle.lan.audio.SoundManager
import ru.seabattle.lan.data.CaptainStats
import ru.seabattle.lan.data.TournamentStore
import ru.seabattle.lan.model.Board
import ru.seabattle.lan.model.BotAI
import ru.seabattle.lan.model.ShotOutcome
import ru.seabattle.lan.network.BluetoothHelper
import ru.seabattle.lan.network.DiscoveredHost
import ru.seabattle.lan.network.GameTransport
import ru.seabattle.lan.network.NetMessage
import ru.seabattle.lan.network.EndpointVault
import ru.seabattle.lan.network.OnlineClient
import ru.seabattle.lan.network.OnlineListener
import ru.seabattle.lan.network.OnlineSyncState
import ru.seabattle.lan.network.TransportListener
import ru.seabattle.lan.network.WifiManagerHelper
import ru.seabattle.lan.ui.BoardView

class MainActivity : AppCompatActivity(), TransportListener, OnlineListener {

    private enum class Screen { MENU, ONLINE, LOBBY, PLACEMENT, BATTLE, LEADERBOARD }
    private enum class LobbyMode { NONE, WIFI_HOST, WIFI_CLIENT, BT_HOST, BT_CLIENT }
    private enum class GameMode { BOT, LOCAL_NET, ONLINE }
    private enum class LeaderboardTab { ONLINE, LOCAL, HISTORY }

    private val colNames = arrayOf("А", "Б", "В", "Г", "Д", "Е", "Ж", "З", "И", "К")

    // Views
    private lateinit var screenMenu: View
    private lateinit var screenOnline: View
    private lateinit var screenLobby: View
    private lateinit var screenPlacement: View
    private lateinit var screenBattle: View
    private lateinit var screenLeaderboard: View

    private lateinit var tvCaptainName: TextView
    private lateinit var tvMenuRankSummary: TextView
    private lateinit var btnMenuSound: TextView
    private lateinit var btnBattleSound: TextView
    private lateinit var menuHeroBlock: View
    private lateinit var cardOnline: View
    private lateinit var cardWifi: View
    private lateinit var cardBt: View
    private lateinit var cardBot: View
    private lateinit var cardLeaderboard: View

    // Online views
    private lateinit var tvOnlineServerStatus: TextView
    private lateinit var layoutOnlineWaiting: LinearLayout
    private lateinit var layoutOnlineControls: LinearLayout
    private lateinit var tvOnlineWaitTitle: TextView
    private lateinit var tvOnlineWaitDetail: TextView
    private lateinit var btnCopyRoomInvite: MaterialButton
    private lateinit var etCreateRoomCode: EditText
    private lateinit var etCreateRoomPass: EditText
    private lateinit var etJoinRoomCode: EditText
    private lateinit var etJoinRoomPass: EditText

    // Local lobby views
    private lateinit var tvLobbyTitle: TextView
    private lateinit var tvLobbyStatus: TextView
    private lateinit var layoutManualIp: LinearLayout
    private lateinit var etManualIp: EditText
    private lateinit var btnLobbyAction: MaterialButton
    private lateinit var tvListHeader: TextView
    private lateinit var listLobbyDevices: ListView

    // Placement views
    private lateinit var tvPlacementTitle: TextView
    private lateinit var tvPlacementHint: TextView
    private lateinit var placementBoardView: BoardView
    private lateinit var btnRotateShip: MaterialButton
    private lateinit var btnReadyBattle: MaterialButton

    // Battle views
    private lateinit var tvTurnBanner: TextView
    private lateinit var tvBattleStats: TextView
    private lateinit var tvCombatLog: TextView
    private lateinit var tvMyFleetHeader: TextView
    private lateinit var enemyBoardView: BoardView
    private lateinit var myBoardView: BoardView
    private lateinit var layoutOnlineEmotes: View
    private lateinit var tvLeaderboardSubtitle: TextView

    // Leaderboard views
    private lateinit var btnTabOnlineRank: MaterialButton
    private lateinit var btnTabRanking: MaterialButton
    private lateinit var btnTabHistory: MaterialButton
    private lateinit var leaderboardListContainer: LinearLayout

    // Managers
    private lateinit var soundManager: SoundManager
    private lateinit var tournamentStore: TournamentStore
    private lateinit var onlineClient: OnlineClient
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wifiHelper = WifiManagerHelper()
    private val btHelper = BluetoothHelper()
    private var transport: GameTransport? = null

    // State
    private var currentScreen = Screen.MENU
    private var gameMode = GameMode.BOT
    private var isHost = true
    private var lobbyMode = LobbyMode.NONE
    private var remoteName = "Соперник"
    private var leaderboardTab = LeaderboardTab.ONLINE
    private var createdRoomCode = ""
    private var createdRoomPass = ""
    private var onlineTurnSecondsLeft = 0
    private var onlinePlayersCount = 0
    private var onlineQueueCount = 0
    private var lastEmoteSentMs = 0L

    private val myBoard = Board()
    private val enemyBoard = Board()
    private val botAI = BotAI()

    private var placeHorizontal = true
    private var myReady = false
    private var opponentReady = false
    private var myTurn = false
    private var waitingShotResult = false
    private var gameOver = false
    private var myRematchRequested = false
    private var opponentRematchRequested = false

    // Match statistics
    private var myShotsFired = 0
    private var myShotsHit = 0
    private var enemyShotsFired = 0
    private var enemyShotsHit = 0

    // Discovery lists
    private val discoveredWifiHosts = mutableListOf<DiscoveredHost>()
    private val discoveredBtDevices = mutableListOf<BluetoothDevice>()
    private lateinit var listAdapter: ArrayAdapter<String>
    private var btReceiverRegistered = false
    private var pendingBtAction: (() -> Unit)? = null

    private val onlineTurnTicker = object : Runnable {
        override fun run() {
            if (gameMode == GameMode.ONLINE && !gameOver && currentScreen == Screen.BATTLE) {
                if (onlineTurnSecondsLeft > 0) {
                    onlineTurnSecondsLeft--
                }
                updateTurnBannerOnly()
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val bluetoothAdapter: BluetoothAdapter?
        get() = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            pendingBtAction?.invoke()
        } else {
            toast("Для игры по Bluetooth нужны запрошенные разрешения")
        }
        pendingBtAction = null
    }

    private val btEnableLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (bluetoothAdapter?.isEnabled == true) {
            pendingBtAction?.invoke()
        } else {
            toast("Включите Bluetooth для продолжения")
        }
        pendingBtAction = null
    }

    private val btReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                    if (device != null && discoveredBtDevices.none { it.address == device.address }) {
                        discoveredBtDevices.add(device)
                        refreshBtList()
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    if (lobbyMode == LobbyMode.BT_CLIENT) {
                        tvLobbyStatus.text = "Поиск завершён. Выберите устройство соперника или нажмите «Искать устройства рядом»."
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tournamentStore = TournamentStore(this)
        soundManager = SoundManager(this)
        soundManager.enabled = tournamentStore.isSoundEnabled()
        onlineClient = OnlineClient(this)

        val root = findViewById<View>(R.id.rootContainer)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        bindViews()
        setupListeners()
        refreshProfileAndSoundUi()
        showScreen(Screen.MENU)
        animateMenuEntrance()
    }

    private fun bindViews() {
        screenMenu = findViewById(R.id.screenMenu)
        screenOnline = findViewById(R.id.screenOnline)
        screenLobby = findViewById(R.id.screenLobby)
        screenPlacement = findViewById(R.id.screenPlacement)
        screenBattle = findViewById(R.id.screenBattle)
        screenLeaderboard = findViewById(R.id.screenLeaderboard)

        tvCaptainName = findViewById(R.id.tvCaptainName)
        tvMenuRankSummary = findViewById(R.id.tvMenuRankSummary)
        btnMenuSound = findViewById(R.id.btnMenuSound)
        btnBattleSound = findViewById(R.id.btnBattleSound)
        menuHeroBlock = findViewById(R.id.menuHeroBlock)
        cardOnline = findViewById(R.id.cardOnline)
        cardWifi = findViewById(R.id.cardWifi)
        cardBt = findViewById(R.id.cardBt)
        cardBot = findViewById(R.id.cardBot)
        cardLeaderboard = findViewById(R.id.cardLeaderboard)

        tvOnlineServerStatus = findViewById(R.id.tvOnlineServerStatus)
        layoutOnlineWaiting = findViewById(R.id.layoutOnlineWaiting)
        layoutOnlineControls = findViewById(R.id.layoutOnlineControls)
        tvOnlineWaitTitle = findViewById(R.id.tvOnlineWaitTitle)
        tvOnlineWaitDetail = findViewById(R.id.tvOnlineWaitDetail)
        btnCopyRoomInvite = findViewById(R.id.btnCopyRoomInvite)
        etCreateRoomCode = findViewById(R.id.etCreateRoomCode)
        etCreateRoomPass = findViewById(R.id.etCreateRoomPass)
        etJoinRoomCode = findViewById(R.id.etJoinRoomCode)
        etJoinRoomPass = findViewById(R.id.etJoinRoomPass)

        tvLobbyTitle = findViewById(R.id.tvLobbyTitle)
        tvLobbyStatus = findViewById(R.id.tvLobbyStatus)
        layoutManualIp = findViewById(R.id.layoutManualIp)
        etManualIp = findViewById(R.id.etManualIp)
        btnLobbyAction = findViewById(R.id.btnLobbyAction)
        tvListHeader = findViewById(R.id.tvListHeader)
        listLobbyDevices = findViewById(R.id.listLobbyDevices)

        tvPlacementTitle = findViewById(R.id.tvPlacementTitle)
        tvPlacementHint = findViewById(R.id.tvPlacementHint)
        placementBoardView = findViewById(R.id.placementBoardView)
        btnRotateShip = findViewById(R.id.btnRotateShip)
        btnReadyBattle = findViewById(R.id.btnReadyBattle)

        tvTurnBanner = findViewById(R.id.tvTurnBanner)
        tvBattleStats = findViewById(R.id.tvBattleStats)
        tvCombatLog = findViewById(R.id.tvCombatLog)
        tvMyFleetHeader = findViewById(R.id.tvMyFleetHeader)
        enemyBoardView = findViewById(R.id.enemyBoardView)
        myBoardView = findViewById(R.id.myBoardView)
        layoutOnlineEmotes = findViewById(R.id.layoutOnlineEmotes)
        tvLeaderboardSubtitle = findViewById(R.id.tvLeaderboardSubtitle)

        btnTabOnlineRank = findViewById(R.id.btnTabOnlineRank)
        btnTabRanking = findViewById(R.id.btnTabRanking)
        btnTabHistory = findViewById(R.id.btnTabHistory)
        leaderboardListContainer = findViewById(R.id.leaderboardListContainer)

        listAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        listLobbyDevices.adapter = listAdapter

        placementBoardView.board = myBoard
        placementBoardView.showShips = true
        myBoardView.board = myBoard
        myBoardView.showShips = true
        myBoardView.interactive = false

        enemyBoardView.board = enemyBoard
        enemyBoardView.showShips = false
        enemyBoardView.interactive = true
    }

    private fun setupListeners() {
        findViewById<View>(R.id.btnProfileBadge).setOnClickListener { v ->
            pulseView(v)
            soundManager.playClick()
            showEditNameDialog()
        }

        val toggleSound: (View) -> Unit = { v ->
            pulseView(v)
            val next = !soundManager.enabled
            soundManager.enabled = next
            tournamentStore.setSoundEnabled(next)
            refreshProfileAndSoundUi()
            if (next) soundManager.playRadar()
        }
        btnMenuSound.setOnClickListener(toggleSound)
        btnBattleSound.setOnClickListener(toggleSound)

        // Main menu mode buttons
        findViewById<MaterialButton>(R.id.btnPlayOnline).setOnClickListener { v ->
            pulseView(v)
            soundManager.playRadar()
            openOnlineScreen()
        }
        findViewById<MaterialButton>(R.id.btnWifiHost).setOnClickListener { v ->
            pulseView(v)
            soundManager.playRadar()
            openWifiHost()
        }
        findViewById<MaterialButton>(R.id.btnWifiJoin).setOnClickListener { v ->
            pulseView(v)
            soundManager.playRadar()
            openWifiClient()
        }
        findViewById<MaterialButton>(R.id.btnBtHost).setOnClickListener { v ->
            pulseView(v)
            soundManager.playRadar()
            withBluetoothReady { openBtHost() }
        }
        findViewById<MaterialButton>(R.id.btnBtJoin).setOnClickListener { v ->
            pulseView(v)
            soundManager.playRadar()
            withBluetoothReady { openBtClient() }
        }
        findViewById<MaterialButton>(R.id.btnPlayBot).setOnClickListener { v ->
            pulseView(v)
            soundManager.playRadar()
            cleanupAllConnections()
            gameMode = GameMode.BOT
            isHost = true
            remoteName = "Адмирал Бот"
            botAI.reset()
            startPlacementPhase()
        }
        cardLeaderboard.setOnClickListener { v ->
            pulseView(v)
            soundManager.playClick()
            openLeaderboard()
        }

        // Online Hub listeners
        findViewById<MaterialButton>(R.id.btnOnlineBack).setOnClickListener {
            soundManager.playClick()
            cleanupAllConnections()
            refreshProfileAndSoundUi()
            showScreen(Screen.MENU)
            animateMenuEntrance()
        }
        findViewById<MaterialButton>(R.id.btnOnlineReconnect).setOnClickListener {
            soundManager.playRadar()
            connectToOnlineServer()
        }
        findViewById<MaterialButton>(R.id.btnOnlineQuickPlay).setOnClickListener { v ->
            pulseView(v)
            soundManager.playRadar()
            if (!onlineClient.isConnected) {
                toast("Сначала дождитесь подключения к серверу")
                connectToOnlineServer()
                return@setOnClickListener
            }
            createdRoomCode = ""
            createdRoomPass = ""
            onlineClient.joinQuickQueue()
        }
        findViewById<MaterialButton>(R.id.btnOnlineCreateRoom).setOnClickListener { v ->
            pulseView(v)
            soundManager.playClick()
            if (!onlineClient.isConnected) {
                toast("Нет связи с сервером")
                connectToOnlineServer()
                return@setOnClickListener
            }
            val code = etCreateRoomCode.text.toString().trim().uppercase()
            val pass = etCreateRoomPass.text.toString().trim()
            if (pass.length < 2) {
                toast("Введите пароль (минимум 2 символа)")
                return@setOnClickListener
            }
            createdRoomPass = pass
            onlineClient.createPrivateRoom(code, pass)
        }
        findViewById<MaterialButton>(R.id.btnOnlineJoinRoom).setOnClickListener { v ->
            pulseView(v)
            soundManager.playClick()
            if (!onlineClient.isConnected) {
                toast("Нет связи с сервером")
                connectToOnlineServer()
                return@setOnClickListener
            }
            val code = etJoinRoomCode.text.toString().trim().uppercase()
            val pass = etJoinRoomPass.text.toString().trim()
            if (code.isEmpty() || pass.isEmpty()) {
                toast("Введите код и пароль комнаты")
                return@setOnClickListener
            }
            onlineClient.joinPrivateRoom(code, pass)
        }
        btnCopyRoomInvite.setOnClickListener {
            soundManager.playClick()
            val link = EndpointVault.sharePageUrl()
            val text = "⚓ Погнали в Морской бой!\nКомната: $createdRoomCode\nПароль: $createdRoomPass\nСкачать игру: $link"
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("SeaBattle Invite", text))
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            try {
                startActivity(Intent.createChooser(shareIntent, "Пригласить друга в Морской бой"))
            } catch (_: Exception) {
                toast("Приглашение скопировано в буфер обмена")
            }
        }
        findViewById<MaterialButton>(R.id.btnCancelOnlineWait).setOnClickListener {
            soundManager.playClick()
            onlineClient.leaveQuickQueue()
            onlineClient.leaveRoomOrMatch()
            showOnlineWaiting(false)
        }

        // Leaderboard listeners
        findViewById<MaterialButton>(R.id.btnLeaderboardBack).setOnClickListener {
            soundManager.playClick()
            refreshProfileAndSoundUi()
            showScreen(Screen.MENU)
            animateMenuEntrance()
        }
        btnTabOnlineRank.setOnClickListener {
            soundManager.playClick()
            leaderboardTab = LeaderboardTab.ONLINE
            renderLeaderboard()
        }
        btnTabRanking.setOnClickListener {
            soundManager.playClick()
            leaderboardTab = LeaderboardTab.LOCAL
            renderLeaderboard()
        }
        btnTabHistory.setOnClickListener {
            soundManager.playClick()
            leaderboardTab = LeaderboardTab.HISTORY
            renderLeaderboard()
        }
        findViewById<MaterialButton>(R.id.btnResetLeaderboard).setOnClickListener {
            soundManager.playClick()
            AlertDialog.Builder(this)
                .setTitle("Сбросить локальную таблицу?")
                .setMessage("Локальный рейтинг и история боёв на этом телефоне будут очищены (онлайн-рейтинг на сервере останется).")
                .setPositiveButton("Сбросить") { _, _ ->
                    tournamentStore.clearAll()
                    renderLeaderboard()
                    refreshProfileAndSoundUi()
                    toast("Локальная таблица очищена")
                }
                .setNegativeButton("Отмена", null)
                .show()
        }

        // Local lobby listeners
        findViewById<MaterialButton>(R.id.btnLobbyBack).setOnClickListener {
            soundManager.playClick()
            cleanupAllConnections()
            refreshProfileAndSoundUi()
            showScreen(Screen.MENU)
            animateMenuEntrance()
        }

        findViewById<MaterialButton>(R.id.btnConnectIp).setOnClickListener {
            soundManager.playClick()
            val raw = etManualIp.text.toString().trim()
            if (raw.isEmpty()) {
                toast("Введите IP-адрес хоста")
                return@setOnClickListener
            }
            val parts = raw.split(":")
            val ip = parts[0]
            val port = parts.getOrNull(1)?.toIntOrNull() ?: WifiManagerHelper.DEFAULT_TCP_PORT
            tvLobbyStatus.text = "Подключение к $ip:$port..."
            wifiHelper.connectToHost(ip, port, currentPlayerName(), this)
        }

        listLobbyDevices.setOnItemClickListener { _, _, position, _ ->
            soundManager.playClick()
            when (lobbyMode) {
                LobbyMode.WIFI_CLIENT -> {
                    val host = discoveredWifiHosts.getOrNull(position) ?: return@setOnItemClickListener
                    tvLobbyStatus.text = "Подключение к ${host.name} (${host.ip})..."
                    wifiHelper.connectToHost(host.ip, host.port, currentPlayerName(), this)
                }
                LobbyMode.BT_CLIENT -> {
                    val device = discoveredBtDevices.getOrNull(position) ?: return@setOnItemClickListener
                    val adapter = bluetoothAdapter ?: return@setOnItemClickListener
                    tvLobbyStatus.text = "Подключение по Bluetooth..."
                    btHelper.connectToDevice(adapter, device, currentPlayerName(), this)
                }
                else -> Unit
            }
        }

        // Placement listeners
        placementBoardView.onCellClick = { x, y ->
            if (!myReady) {
                val nextIndex = myBoard.ships.size
                if (nextIndex < Board.STANDARD_FLEET.size) {
                    val len = Board.STANDARD_FLEET[nextIndex]
                    if (myBoard.placeShip(x, y, len, placeHorizontal)) {
                        soundManager.playShipPlace()
                        placementBoardView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        placementBoardView.triggerPlaceRipple(myBoard.ships.last().cells)
                        updatePlacementUi()
                    } else {
                        soundManager.playClick()
                        toast("Нельзя поставить здесь (корабли не должны касаться)")
                    }
                }
            }
        }

        btnRotateShip.setOnClickListener { v ->
            pulseView(v)
            soundManager.playClick()
            placeHorizontal = !placeHorizontal
            updatePlacementUi()
        }

        findViewById<MaterialButton>(R.id.btnRandomFleet).setOnClickListener { v ->
            pulseView(v)
            if (!myReady) {
                soundManager.playShipPlace()
                myBoard.randomizeFleet()
                placementBoardView.triggerPlaceRipple(myBoard.ships.flatMap { it.cells })
                updatePlacementUi()
            }
        }

        findViewById<MaterialButton>(R.id.btnClearFleet).setOnClickListener { v ->
            pulseView(v)
            if (!myReady) {
                soundManager.playClick()
                myBoard.clear()
                updatePlacementUi()
            }
        }

        btnReadyBattle.setOnClickListener { v ->
            pulseView(v)
            if (!myBoard.isFleetComplete()) return@setOnClickListener
            soundManager.playRadar()
            myReady = true
            btnReadyBattle.isEnabled = false
            when (gameMode) {
                GameMode.BOT -> {
                    opponentReady = true
                    startBattlePhase()
                }
                GameMode.LOCAL_NET -> {
                    tvPlacementHint.text = if (opponentReady) {
                        "Оба капитана готовы! Выходим в море..."
                    } else {
                        "Вы готовы! Ждём, пока $remoteName расставит корабли..."
                    }
                    transport?.send(NetMessage.Ready)
                    if (opponentReady) {
                        startBattlePhase()
                    }
                }
                GameMode.ONLINE -> {
                    tvPlacementHint.text = if (opponentReady) {
                        "Отправляем флот на сервер..."
                    } else {
                        "Флот принят! Ждём готовности капитана $remoteName..."
                    }
                    onlineClient.submitFleet(myBoard.ships)
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnPlacementExit).setOnClickListener {
            soundManager.playClick()
            confirmExitToMenu()
        }

        findViewById<MaterialButton>(R.id.btnBattleExit).setOnClickListener {
            soundManager.playClick()
            confirmExitToMenu()
        }

        enemyBoardView.onCellClick = { x, y ->
            handlePlayerShot(x, y)
        }

        val emoteButtons = listOf(
            Pair(R.id.btnEmote1, 1),
            Pair(R.id.btnEmote2, 2),
            Pair(R.id.btnEmote3, 3),
            Pair(R.id.btnEmote4, 4),
            Pair(R.id.btnEmote5, 5)
        )
        for ((btnId, emoteId) in emoteButtons) {
            findViewById<View>(btnId).setOnClickListener { v ->
                if (gameMode != GameMode.ONLINE || gameOver) return@setOnClickListener
                val now = System.currentTimeMillis()
                if (now - lastEmoteSentMs < 2000L) return@setOnClickListener
                lastEmoteSentMs = now
                pulseView(v)
                soundManager.playClick()
                onlineClient.sendEmote(emoteId)
                tvCombatLog.text = "Вы: ${emoteText(emoteId)}"
            }
        }
    }

    // --- Online Hub ---

    private fun openOnlineScreen() {
        cleanupAllConnections()
        gameMode = GameMode.ONLINE
        showOnlineWaiting(false)
        showScreen(Screen.ONLINE)
        connectToOnlineServer()
    }

    private fun connectToOnlineServer() {
        tvOnlineServerStatus.text = "Подключение к боевому серверу..."
        tvOnlineServerStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
        onlineClient.connect(tournamentStore.getPlayerToken(), currentPlayerName())
    }

    private fun showOnlineWaiting(waiting: Boolean, title: String = "", detail: String = "", showCopy: Boolean = false) {
        layoutOnlineWaiting.visibility = if (waiting) View.VISIBLE else View.GONE
        layoutOnlineControls.visibility = if (waiting) View.GONE else View.VISIBLE
        if (waiting) {
            tvOnlineWaitTitle.text = title
            tvOnlineWaitDetail.text = detail
            btnCopyRoomInvite.visibility = if (showCopy) View.VISIBLE else View.GONE
        }
    }

    private fun updateOnlineStatsPill() {
        tvOnlineServerStatus.text = "🟢 Сервер в сети • Капитанов: $onlinePlayersCount • В очереди: $onlineQueueCount"
        tvOnlineServerStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
    }

    // --- OnlineListener Callbacks ---

    override fun onOnlineConnected(onlineCount: Int, queueCount: Int) {
        runOnUiThread {
            onlinePlayersCount = onlineCount
            onlineQueueCount = queueCount
            updateOnlineStatsPill()
        }
    }

    override fun onOnlineStats(onlineCount: Int, queueCount: Int) {
        runOnUiThread {
            onlinePlayersCount = onlineCount
            onlineQueueCount = queueCount
            if (currentScreen == Screen.ONLINE) {
                updateOnlineStatsPill()
            }
        }
    }

    override fun onQueueJoined(queueCount: Int) {
        runOnUiThread {
            onlineQueueCount = queueCount
            updateOnlineStatsPill()
            showOnlineWaiting(
                waiting = true,
                title = "📡 Поиск случайного соперника...",
                detail = "Вы в очереди автоподбора. Как только подключится свободный капитан, бой начнётся автоматически.",
                showCopy = false
            )
        }
    }

    override fun onQueueLeft() {
        runOnUiThread {
            if (currentScreen == Screen.ONLINE) {
                showOnlineWaiting(false)
            }
        }
    }

    override fun onRoomCreated(code: String) {
        runOnUiThread {
            createdRoomCode = code
            soundManager.playRadar()
            showOnlineWaiting(
                waiting = true,
                title = "🔐 Комната создана: $code",
                detail = "Передайте другу код и пароль.\nКод комнаты: $code\nПароль: $createdRoomPass\n\nОжидание подключения друга...",
                showCopy = true
            )
        }
    }

    override fun onMatchFound(roomId: String, opponentName: String, yourTurn: Boolean) {
        runOnUiThread {
            gameMode = GameMode.ONLINE
            remoteName = opponentName.ifBlank { "Соперник" }
            isHost = yourTurn
            soundManager.playRadar()
            toast("Соперник найден: $remoteName!")
            startPlacementPhase()
        }
    }

    override fun onStateSync(state: OnlineSyncState) {
        runOnUiThread {
            gameMode = GameMode.ONLINE
            remoteName = state.opponentName.ifBlank { "Соперник" }
            myReady = state.myReady
            opponentReady = state.opponentReady
            myTurn = state.yourTurn
            onlineTurnSecondsLeft = state.turnSeconds
            waitingShotResult = false
            gameOver = false

            myBoard.restoreFromSync(state.myShips, state.myCells, 0)
            enemyBoard.restoreFromSync(emptyList(), state.enemyCells, state.enemySunkCount)

            soundManager.playRadar()
            toast("Возврат в активный бой с $remoteName!")

            if (state.phase == "BATTLE") {
                tvMyFleetHeader.text = "Флот капитана ${currentPlayerName()}"
                tvCombatLog.text = "Соединение восстановлено — продолжаем бой!"
                layoutOnlineEmotes.visibility = View.VISIBLE
                showScreen(Screen.BATTLE)
                updateBattleUi()
                mainHandler.removeCallbacks(onlineTurnTicker)
                mainHandler.postDelayed(onlineTurnTicker, 1000L)
            } else {
                tvPlacementTitle.text = "⚓ Бой vs $remoteName"
                showScreen(Screen.PLACEMENT)
                updatePlacementUi()
                if (myReady) {
                    btnReadyBattle.isEnabled = false
                    tvPlacementHint.text = "Флот уже на сервере! Ждём капитана $remoteName..."
                }
            }
        }
    }

    override fun onOpponentEmote(emoteId: Int, senderName: String) {
        runOnUiThread {
            if (currentScreen != Screen.BATTLE) return@runOnUiThread
            soundManager.playRadar()
            val label = emoteText(emoteId)
            tvCombatLog.text = "$senderName: $label"
            pulseView(tvCombatLog)
        }
    }

    private fun emoteText(emoteId: Int): String = when (emoteId) {
        1 -> "🎯 Отличный выстрел!"
        2 -> "🔥 Топлю!"
        3 -> "😅 Упс!"
        4 -> "👏 Хорошая игра!"
        else -> "⚓ Полный вперёд!"
    }

    override fun onOpponentReady() {
        runOnUiThread {
            opponentReady = true
            soundManager.playRadar()
            if (!myReady) {
                tvPlacementHint.text = "$remoteName уже готов! Завершите расстановку флота."
            }
        }
    }

    override fun onBattleStart(yourTurn: Boolean, turnSeconds: Int) {
        runOnUiThread {
            myTurn = yourTurn
            onlineTurnSecondsLeft = turnSeconds
            startBattlePhase()
        }
    }

    override fun onOnlineShotEvent(
        isMyShot: Boolean,
        x: Int,
        y: Int,
        outcome: ShotOutcome,
        sunkCells: List<Pair<Int, Int>>,
        nextTurnIsYou: Boolean,
        turnSeconds: Int,
        isAuto: Boolean
    ) {
        runOnUiThread {
            if (gameOver) return@runOnUiThread
            waitingShotResult = false
            onlineTurnSecondsLeft = turnSeconds
            val coord = coordLabel(x, y)
            val autoTag = if (isAuto) " (авто по таймеру)" else ""

            if (isMyShot) {
                myShotsFired++
                if (outcome == ShotOutcome.HIT || outcome == ShotOutcome.SUNK) {
                    myShotsHit++
                }
                enemyBoard.applyRemoteShotResult(x, y, outcome, sunkCells)
                enemyBoardView.triggerShotEffect(x, y, outcome, sunkCells)
                playOutcomeSound(outcome)
                tvCombatLog.text = when (outcome) {
                    ShotOutcome.MISS -> "Залп $coord$autoTag — ВСПЛЕСК (мимо)"
                    ShotOutcome.HIT -> "Залп $coord$autoTag — ПОПАДАНИЕ! Стреляйте ещё!"
                    ShotOutcome.SUNK -> "Залп $coord$autoTag — КОРАБЛЬ ПОТОПЛЕН!"
                    ShotOutcome.ALREADY_SHOT -> tvCombatLog.text
                }
            } else {
                enemyShotsFired++
                if (outcome == ShotOutcome.HIT || outcome == ShotOutcome.SUNK) {
                    enemyShotsHit++
                }
                myBoard.receiveShot(x, y)
                myBoardView.triggerShotEffect(x, y, outcome, sunkCells)
                playOutcomeSound(outcome)
                tvCombatLog.text = when (outcome) {
                    ShotOutcome.MISS -> "$remoteName → $coord$autoTag: мимо!"
                    ShotOutcome.HIT -> "$remoteName → $coord$autoTag: ПОПАДАНИЕ!"
                    ShotOutcome.SUNK -> "$remoteName → $coord$autoTag: наш корабль потоплен!"
                    ShotOutcome.ALREADY_SHOT -> tvCombatLog.text
                }
            }

            myTurn = nextTurnIsYou
            updateBattleUi()
        }
    }

    override fun onOnlineGameOver(
        won: Boolean,
        reason: String,
        earnedPoints: Int,
        mySunkCount: Int,
        enemySunkCount: Int,
        accuracy: Int
    ) {
        runOnUiThread {
            if (gameOver) return@runOnUiThread
            finishGame(won = won, onlineReason = reason, onlinePointsOverride = earnedPoints)
        }
    }

    override fun onOpponentConnectionState(connected: Boolean, waitSeconds: Int) {
        runOnUiThread {
            if (connected) {
                toast("$remoteName вернулся в бой!")
                tvCombatLog.text = "$remoteName переподключился — бой продолжается!"
            } else {
                toast("$remoteName потерял связь. Ждём ${waitSeconds}с...")
                tvCombatLog.text = "У $remoteName пропала связь (ожидание ${waitSeconds}с)..."
            }
        }
    }

    override fun onOnlineRematchOffer() {
        runOnUiThread {
            opponentRematchRequested = true
            soundManager.playRadar()
            toast("$remoteName предлагает реванш!")
        }
    }

    override fun onOnlineRematchStart(opponentName: String) {
        runOnUiThread {
            remoteName = opponentName.ifBlank { remoteName }
            soundManager.playRadar()
            startPlacementPhase()
        }
    }

    override fun onOnlineError(message: String) {
        runOnUiThread {
            toast(message)
            if (currentScreen == Screen.PLACEMENT && myReady) {
                myReady = false
                btnReadyBattle.isEnabled = true
                tvPlacementHint.text = message
            }
        }
    }

    override fun onOnlineDisconnected(reason: String) {
        runOnUiThread {
            mainHandler.removeCallbacks(onlineTurnTicker)
            if (currentScreen == Screen.ONLINE) {
                showOnlineWaiting(false)
                tvOnlineServerStatus.text = "🔴 $reason (нажмите ↻ для переподключения)"
                tvOnlineServerStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_red))
            } else if (gameMode == GameMode.ONLINE && (currentScreen == Screen.PLACEMENT || currentScreen == Screen.BATTLE)) {
                toast("Связь прервана! Откройте «Играть онлайн» в течение 60 сек, чтобы вернуться в бой.")
                cleanupAllConnections()
                refreshProfileAndSoundUi()
                showScreen(Screen.MENU)
                animateMenuEntrance()
            }
        }
    }

    // --- Profile & Animations ---

    private fun currentPlayerName(): String = tournamentStore.getPlayerName()

    private fun refreshProfileAndSoundUi() {
        val name = currentPlayerName()
        tvCaptainName.text = "Капитан: $name"
        tvMenuRankSummary.text = tournamentStore.getPlayerRankSummary(name)
        val icon = if (soundManager.enabled) "🔊" else "🔇"
        btnMenuSound.text = icon
        btnBattleSound.text = icon
    }

    private fun showEditNameDialog() {
        val input = EditText(this).apply {
            setText(currentPlayerName())
            hint = "Введите позывной капитана"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            filters = arrayOf(InputFilter.LengthFilter(24))
            setSelection(text.length)
        }
        val wrap = LinearLayout(this).apply {
            setPadding(52, 24, 52, 8)
            addView(input, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        AlertDialog.Builder(this)
            .setTitle("Имя капитана")
            .setMessage("Это имя увидят соперники в онлайне, Wi-Fi и Bluetooth, а также оно попадёт в турнирную таблицу.")
            .setView(wrap)
            .setPositiveButton("Сохранить") { _, _ ->
                val entered = input.text.toString().trim()
                if (entered.isNotEmpty()) {
                    tournamentStore.setPlayerName(entered)
                    if (onlineClient.isConnected) {
                        onlineClient.updateName(entered)
                    }
                    refreshProfileAndSoundUi()
                    soundManager.playRadar()
                    toast("Позывной обновлён: $entered")
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun animateMenuEntrance() {
        val items = listOf(menuHeroBlock, cardOnline, cardWifi, cardBt, cardBot, cardLeaderboard)
        val interp = DecelerateInterpolator()
        items.forEachIndexed { idx, view ->
            view.alpha = 0f
            view.translationY = 36f
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(idx * 45L)
                .setDuration(290L)
                .setInterpolator(interp)
                .start()
        }
    }

    private fun pulseView(view: View) {
        view.animate().cancel()
        view.scaleX = 0.94f
        view.scaleY = 0.94f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(140L)
            .start()
    }

    // --- Tournament Leaderboard Screen ---

    private fun openLeaderboard() {
        showScreen(Screen.LEADERBOARD)
        renderLeaderboard()
    }

    private fun renderLeaderboard() {
        leaderboardListContainer.removeAllViews()
        val myName = currentPlayerName()

        btnTabOnlineRank.alpha = if (leaderboardTab == LeaderboardTab.ONLINE) 1.0f else 0.6f
        btnTabRanking.alpha = if (leaderboardTab == LeaderboardTab.LOCAL) 1.0f else 0.6f
        btnTabHistory.alpha = if (leaderboardTab == LeaderboardTab.HISTORY) 1.0f else 0.6f

        when (leaderboardTab) {
            LeaderboardTab.ONLINE -> {
                leaderboardListContainer.addView(makeEmptyStateText("Загрузка глобального онлайн-рейтинга..."))
                onlineClient.fetchGlobalLeaderboard { data, err ->
                    runOnUiThread {
                        if (currentScreen != Screen.LEADERBOARD || leaderboardTab != LeaderboardTab.ONLINE) return@runOnUiThread
                        leaderboardListContainer.removeAllViews()
                        if (err != null || data == null) {
                            leaderboardListContainer.addView(makeEmptyStateText(err ?: "Не удалось загрузить рейтинг"))
                            return@runOnUiThread
                        }
                        if (data.season.isNotBlank()) {
                            tvLeaderboardSubtitle.text = "Сезон ${data.season} • Победа: +100 • Корабль: +10 • Точность ≥40%: +25"
                        }
                        if (data.players.isEmpty()) {
                            leaderboardListContainer.addView(makeEmptyStateText("Онлайн-таблица сезона пока пуста.\nСтаньте первым чемпионом!"))
                            return@runOnUiThread
                        }
                        renderCaptainList(data.players, myName)
                    }
                }
            }
            LeaderboardTab.LOCAL -> {
                val standings = tournamentStore.getStandings()
                if (standings.isEmpty()) {
                    leaderboardListContainer.addView(makeEmptyStateText("Пока нет завершённых боёв.\nСыграйте онлайн, по Wi-Fi, Bluetooth или с ботом!"))
                    return
                }
                renderCaptainList(standings, myName)
            }
            LeaderboardTab.HISTORY -> {
                val history = tournamentStore.getHistory()
                if (history.isEmpty()) {
                    leaderboardListContainer.addView(makeEmptyStateText("История боёв пока пуста."))
                    return
                }
                for (m in history) {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_card)
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) }
                    }
                    val topRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val outcomeTv = TextView(this).apply {
                        text = if (m.won) "🏆 ПОБЕДА (+${m.pointsEarned})" else "💥 ПОРАЖЕНИЕ (+${m.pointsEarned})"
                        textSize = 14f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(
                            ContextCompat.getColor(
                                this@MainActivity,
                                if (m.won) R.color.accent_green else R.color.accent_red
                            )
                        )
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val metaTv = TextView(this).apply {
                        text = "${m.mode} • ${m.timestamp}"
                        textSize = 11f
                        setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                    }
                    topRow.addView(outcomeTv)
                    topRow.addView(metaTv)

                    val detailTv = TextView(this).apply {
                        text = "${m.playerName} vs ${m.opponentName}   |   Корабли: ${m.mySunk}:${m.enemySunk}   |   Точн.: ${m.accuracy}%"
                        textSize = 12f
                        setTextColor(Color.WHITE)
                        setPadding(0, dp(4), 0, 0)
                    }
                    card.addView(topRow)
                    card.addView(detailTv)
                    leaderboardListContainer.addView(card)
                }
            }
        }
    }

    private fun renderCaptainList(standings: List<CaptainStats>, myName: String) {
        standings.forEachIndexed { index, st ->
            val medal = when (index) {
                0 -> "🥇"
                1 -> "🥈"
                2 -> "🥉"
                else -> "#${index + 1}"
            }
            val isMe = st.name.equals(myName, ignoreCase = true)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(
                    this@MainActivity,
                    if (isMe) R.drawable.bg_card_gold else R.drawable.bg_card
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }

            val rankTv = TextView(this).apply {
                text = medal
                textSize = if (index < 3) 22f else 16f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.accent_gold))
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(42), LinearLayout.LayoutParams.WRAP_CONTENT)
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(8)
                }
            }
            val nameTv = TextView(this).apply {
                text = if (isMe) "${st.name} (Вы)" else st.name
                textSize = 16f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
            }
            val subTv = TextView(this).apply {
                text = "Побед: ${st.wins}  •  Пораж.: ${st.losses}  •  Винрейт: ${st.winRate}%  •  Точн.: ${st.accuracy}%"
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            }
            infoCol.addView(nameTv)
            infoCol.addView(subTv)

            val ptsTv = TextView(this).apply {
                text = "${st.points}\nочк."
                gravity = Gravity.END
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.accent_cyan))
            }

            card.addView(rankTv)
            card.addView(infoCol)
            card.addView(ptsTv)
            leaderboardListContainer.addView(card)
        }
    }

    private fun makeEmptyStateText(msg: String): TextView {
        return TextView(this).apply {
            text = msg
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            setPadding(dp(20), dp(48), dp(20), dp(48))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // --- Wi-Fi Lobby ---

    private fun openWifiHost() {
        cleanupAllConnections()
        gameMode = GameMode.LOCAL_NET
        lobbyMode = LobbyMode.WIFI_HOST
        showScreen(Screen.LOBBY)
        tvLobbyTitle.text = "📡 Wi-Fi: Создать игру"
        tvLobbyStatus.text = "Запуск сервера..."
        layoutManualIp.visibility = View.GONE
        btnLobbyAction.visibility = View.GONE
        tvListHeader.visibility = View.GONE
        listLobbyDevices.visibility = View.GONE

        wifiHelper.startHost(
            deviceName = currentPlayerName(),
            onPortReady = { ip, port ->
                runOnUiThread {
                    tvLobbyStatus.text = "Ожидание игрока в одной Wi-Fi сети...\n\nКапитан: ${currentPlayerName()}\nВаш IP: $ip:$port\n(Второй телефон найдёт игру автоматически или сможет ввести этот IP)"
                }
            },
            listener = this
        )
    }

    private fun openWifiClient() {
        cleanupAllConnections()
        gameMode = GameMode.LOCAL_NET
        lobbyMode = LobbyMode.WIFI_CLIENT
        discoveredWifiHosts.clear()
        listAdapter.clear()
        showScreen(Screen.LOBBY)
        tvLobbyTitle.text = "📡 Wi-Fi: Поиск игры"
        tvLobbyStatus.text = "Ищем игры в локальной Wi-Fi сети..."
        layoutManualIp.visibility = View.VISIBLE
        btnLobbyAction.visibility = View.GONE
        tvListHeader.visibility = View.VISIBLE
        tvListHeader.text = "Игры в вашей Wi-Fi сети:"
        listLobbyDevices.visibility = View.VISIBLE

        wifiHelper.startDiscovery { hosts ->
            runOnUiThread {
                if (lobbyMode != LobbyMode.WIFI_CLIENT) return@runOnUiThread
                discoveredWifiHosts.clear()
                discoveredWifiHosts.addAll(hosts)
                listAdapter.clear()
                if (hosts.isEmpty()) {
                    tvLobbyStatus.text = "Ищем игры в локальной Wi-Fi сети... (на втором телефоне нажмите «Создать»)"
                } else {
                    tvLobbyStatus.text = "Найдено игр: ${hosts.size}. Нажмите на игру для подключения."
                    listAdapter.addAll(hosts.map { "⚓ ${it.name}  —  ${it.ip}:${it.port}" })
                }
                listAdapter.notifyDataSetChanged()
            }
        }
    }

    // --- Bluetooth Lobby ---

    private fun withBluetoothReady(action: () -> Unit) {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            toast("Bluetooth не поддерживается на этом устройстве")
            return
        }
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            pendingBtAction = { withBluetoothReady(action) }
            btPermissionLauncher.launch(missing.toTypedArray())
            return
        }
        if (!adapter.isEnabled) {
            pendingBtAction = action
            btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        action()
    }

    @SuppressLint("MissingPermission")
    private fun openBtHost() {
        cleanupAllConnections()
        val adapter = bluetoothAdapter ?: return
        gameMode = GameMode.LOCAL_NET
        lobbyMode = LobbyMode.BT_HOST
        showScreen(Screen.LOBBY)
        tvLobbyTitle.text = "🔵 Bluetooth: Создать"
        tvLobbyStatus.text = "Ожидание подключения по Bluetooth...\nКапитан: ${currentPlayerName()}\nУстройство: ${adapter.name ?: currentPlayerName()}"
        layoutManualIp.visibility = View.GONE
        tvListHeader.visibility = View.GONE
        listLobbyDevices.visibility = View.GONE
        btnLobbyAction.visibility = View.VISIBLE
        btnLobbyAction.text = "Сделать телефон видимым (5 мин)"
        btnLobbyAction.setOnClickListener {
            soundManager.playRadar()
            val discoverableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
            }
            startActivity(discoverableIntent)
        }

        btHelper.startHost(adapter, currentPlayerName(), this)
    }

    @SuppressLint("MissingPermission")
    private fun openBtClient() {
        cleanupAllConnections()
        val adapter = bluetoothAdapter ?: return
        gameMode = GameMode.LOCAL_NET
        lobbyMode = LobbyMode.BT_CLIENT
        discoveredBtDevices.clear()
        showScreen(Screen.LOBBY)
        tvLobbyTitle.text = "🔵 Bluetooth: Поиск"
        tvLobbyStatus.text = "Выберите сопряжённое устройство или дождитесь обнаружения нового..."
        layoutManualIp.visibility = View.GONE
        tvListHeader.visibility = View.VISIBLE
        tvListHeader.text = "Bluetooth-устройства (нажмите для подключения):"
        listLobbyDevices.visibility = View.VISIBLE
        btnLobbyAction.visibility = View.VISIBLE
        btnLobbyAction.text = "Искать устройства рядом"
        btnLobbyAction.setOnClickListener {
            soundManager.playRadar()
            startBtScan(adapter)
        }

        adapter.bondedDevices?.forEach { device ->
            discoveredBtDevices.add(device)
        }
        refreshBtList()
        startBtScan(adapter)
    }

    @SuppressLint("MissingPermission")
    private fun startBtScan(adapter: BluetoothAdapter) {
        if (!btReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            ContextCompat.registerReceiver(this, btReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            btReceiverRegistered = true
        }
        if (adapter.isDiscovering) {
            adapter.cancelDiscovery()
        }
        adapter.startDiscovery()
        tvLobbyStatus.text = "Сканирование Bluetooth-устройств рядом..."
    }

    @SuppressLint("MissingPermission")
    private fun refreshBtList() {
        listAdapter.clear()
        val items = discoveredBtDevices.map { dev ->
            val name = dev.name ?: "Без имени"
            val tag = if (dev.bondState == BluetoothDevice.BOND_BONDED) " [сопряж.]" else ""
            "$name$tag\n${dev.address}"
        }
        listAdapter.addAll(items)
        listAdapter.notifyDataSetChanged()
    }

    // --- Local TransportListener ---

    override fun onConnected(transport: GameTransport, isHost: Boolean) {
        runOnUiThread {
            this.transport = transport
            this.isHost = isHost
            this.gameMode = GameMode.LOCAL_NET
            this.lobbyMode = LobbyMode.NONE
            unregisterBtReceiver()
            soundManager.playRadar()
            toast("Соединение установлено (${transport.label})")
            startPlacementPhase()
        }
    }

    override fun onMessage(message: NetMessage) {
        runOnUiThread {
            when (message) {
                is NetMessage.Hello -> {
                    remoteName = message.name.trim().ifEmpty { "Соперник" }
                    updateBattleUi()
                }
                NetMessage.Ready -> {
                    opponentReady = true
                    soundManager.playRadar()
                    if (myReady) {
                        startBattlePhase()
                    } else {
                        tvPlacementHint.text = "$remoteName уже готов! Завершите расстановку флота."
                    }
                }
                is NetMessage.Shot -> handleIncomingLocalShot(message.x, message.y)
                is NetMessage.ShotResult -> handleLocalShotResult(message.x, message.y, message.outcome, message.sunkCells)
                NetMessage.Rematch -> {
                    opponentRematchRequested = true
                    soundManager.playRadar()
                    if (myRematchRequested) {
                        startPlacementPhase()
                    } else {
                        toast("$remoteName предлагает реванш!")
                    }
                }
                NetMessage.Disconnect -> onDisconnected("$remoteName вышел из боя")
            }
        }
    }

    override fun onDisconnected(reason: String) {
        runOnUiThread {
            if (gameMode != GameMode.LOCAL_NET || transport == null) return@runOnUiThread
            cleanupAllConnections()
            toast(reason)
            refreshProfileAndSoundUi()
            showScreen(Screen.MENU)
            animateMenuEntrance()
        }
    }

    override fun onError(error: String) {
        runOnUiThread {
            if (screenLobby.visibility == View.VISIBLE) {
                tvLobbyStatus.text = error
            }
            toast(error)
        }
    }

    // --- Placement Phase ---

    private fun startPlacementPhase() {
        mainHandler.removeCallbacks(onlineTurnTicker)
        myBoard.clear()
        enemyBoard.clear()
        myReady = false
        opponentReady = false
        waitingShotResult = false
        gameOver = false
        myRematchRequested = false
        opponentRematchRequested = false
        placeHorizontal = true

        tvPlacementTitle.text = if (gameMode == GameMode.ONLINE) "⚓ Бой vs $remoteName" else "⚓ Расстановка флота"
        showScreen(Screen.PLACEMENT)
        updatePlacementUi()
    }

    private fun updatePlacementUi() {
        placementBoardView.invalidate()
        val idx = myBoard.ships.size
        val dirText = if (placeHorizontal) "горизонтально →" else "вертикально ↓"
        btnRotateShip.text = if (placeHorizontal) "Повернуть (→)" else "Повернуть (↓)"
        if (idx < Board.STANDARD_FLEET.size) {
            val len = Board.STANDARD_FLEET[idx]
            tvPlacementHint.text = "Корабль ${idx + 1}/10: $len-палубный ($dirText)"
            btnReadyBattle.isEnabled = false
        } else {
            tvPlacementHint.text = "Весь флот готов! Нажмите «Готов к бою!»"
            btnReadyBattle.isEnabled = !myReady
        }
    }

    // --- Battle Phase ---

    private fun startBattlePhase() {
        gameOver = false
        waitingShotResult = false
        if (gameMode != GameMode.ONLINE) {
            myTurn = isHost
        }
        myShotsFired = 0
        myShotsHit = 0
        enemyShotsFired = 0
        enemyShotsHit = 0

        tvMyFleetHeader.text = "Флот капитана ${currentPlayerName()}"
        tvCombatLog.text = if (myTurn) "Нажмите на клетку радара соперника для залпа!" else "Приготовьтесь — первый залп делает $remoteName"
        layoutOnlineEmotes.visibility = if (gameMode == GameMode.ONLINE) View.VISIBLE else View.GONE
        showScreen(Screen.BATTLE)
        soundManager.playRadar()
        updateBattleUi()

        mainHandler.removeCallbacks(onlineTurnTicker)
        if (gameMode == GameMode.ONLINE) {
            mainHandler.postDelayed(onlineTurnTicker, 1000L)
        }
    }

    private fun coordLabel(x: Int, y: Int): String {
        val col = colNames.getOrElse(x) { "?" }
        return "$col${y + 1}"
    }

    private fun handlePlayerShot(x: Int, y: Int) {
        if (gameOver || !myTurn || waitingShotResult) return
        if (!enemyBoard.canShootAt(x, y)) return

        soundManager.playShot()
        enemyBoardView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

        when (gameMode) {
            GameMode.BOT -> {
                myShotsFired++
                val (outcome, sunkCells) = botAI.board.receiveShot(x, y)
                handleLocalShotResult(x, y, outcome, sunkCells)
            }
            GameMode.LOCAL_NET -> {
                myShotsFired++
                waitingShotResult = true
                tvCombatLog.text = "Залп по ${coordLabel(x, y)}..."
                transport?.send(NetMessage.Shot(x, y))
            }
            GameMode.ONLINE -> {
                waitingShotResult = true
                tvCombatLog.text = "Залп по ${coordLabel(x, y)}..."
                onlineClient.fireShot(x, y)
            }
        }
    }

    private fun handleIncomingLocalShot(x: Int, y: Int) {
        if (gameOver) return
        enemyShotsFired++
        val (outcome, sunkCells) = myBoard.receiveShot(x, y)
        if (outcome == ShotOutcome.HIT || outcome == ShotOutcome.SUNK) {
            enemyShotsHit++
        }
        transport?.send(NetMessage.ShotResult(x, y, outcome, sunkCells))
        myBoardView.triggerShotEffect(x, y, outcome, sunkCells)
        playOutcomeSound(outcome)

        val coord = coordLabel(x, y)
        tvCombatLog.text = when (outcome) {
            ShotOutcome.MISS -> "$remoteName выстрелил в $coord — МИМО!"
            ShotOutcome.HIT -> "$remoteName попал в наш корабль ($coord)!"
            ShotOutcome.SUNK -> "$remoteName потопил наш корабль ($coord)!"
            ShotOutcome.ALREADY_SHOT -> tvCombatLog.text
        }

        if (myBoard.allOwnShipsSunk()) {
            finishGame(won = false)
            return
        }
        if (outcome == ShotOutcome.MISS) {
            myTurn = true
        }
        updateBattleUi()
    }

    private fun handleLocalShotResult(
        x: Int,
        y: Int,
        outcome: ShotOutcome,
        sunkCells: List<Pair<Int, Int>>
    ) {
        waitingShotResult = false
        if (outcome == ShotOutcome.HIT || outcome == ShotOutcome.SUNK) {
            myShotsHit++
        }
        enemyBoard.applyRemoteShotResult(x, y, outcome, sunkCells)
        enemyBoardView.triggerShotEffect(x, y, outcome, sunkCells)
        playOutcomeSound(outcome)

        val coord = coordLabel(x, y)
        tvCombatLog.text = when (outcome) {
            ShotOutcome.MISS -> "Залп $coord — ВСПЛЕСК (мимо)"
            ShotOutcome.HIT -> "Залп $coord — ПОПАДАНИЕ! Стреляйте ещё!"
            ShotOutcome.SUNK -> "Залп $coord — КОРАБЛЬ ПОТОПЛЕН! Огонь!"
            ShotOutcome.ALREADY_SHOT -> tvCombatLog.text
        }

        if (enemyBoard.sunkEnemyShipsCount >= Board.STANDARD_FLEET.size) {
            finishGame(won = true)
            return
        }

        if (outcome == ShotOutcome.MISS) {
            myTurn = false
            updateBattleUi()
            if (gameMode == GameMode.BOT) {
                scheduleBotTurn()
            }
        } else {
            myTurn = true
            updateBattleUi()
        }
    }

    private fun playOutcomeSound(outcome: ShotOutcome) {
        when (outcome) {
            ShotOutcome.MISS -> soundManager.playSplash()
            ShotOutcome.HIT -> soundManager.playHit()
            ShotOutcome.SUNK -> soundManager.playSunk()
            ShotOutcome.ALREADY_SHOT -> Unit
        }
    }

    private fun scheduleBotTurn() {
        mainHandler.postDelayed({
            if (gameMode != GameMode.BOT || gameOver || myTurn) return@postDelayed
            enemyShotsFired++
            val (bx, by) = botAI.chooseShot(myBoard)
            val (outcome, sunkCells) = myBoard.receiveShot(bx, by)
            if (outcome == ShotOutcome.HIT || outcome == ShotOutcome.SUNK) {
                enemyShotsHit++
            }
            botAI.recordOutcome(bx, by, outcome)
            myBoardView.triggerShotEffect(bx, by, outcome, sunkCells)
            playOutcomeSound(outcome)

            val coord = coordLabel(bx, by)
            tvCombatLog.text = when (outcome) {
                ShotOutcome.MISS -> "Адмирал Бот выстрелил в $coord — мимо!"
                ShotOutcome.HIT -> "Адмирал Бот попал в $coord!"
                ShotOutcome.SUNK -> "Адмирал Бот потопил корабль ($coord)!"
                ShotOutcome.ALREADY_SHOT -> tvCombatLog.text
            }

            if (myBoard.allOwnShipsSunk()) {
                finishGame(won = false)
                return@postDelayed
            }
            if (outcome == ShotOutcome.MISS) {
                myTurn = true
                updateBattleUi()
            } else {
                updateBattleUi()
                scheduleBotTurn()
            }
        }, 620)
    }

    private fun updateTurnBannerOnly() {
        if (gameOver) return
        val timerSuffix = if (gameMode == GameMode.ONLINE && onlineTurnSecondsLeft > 0) " (${onlineTurnSecondsLeft}с)" else ""
        if (myTurn) {
            tvTurnBanner.text = "🎯 ВАШ ХОД$timerSuffix"
            tvTurnBanner.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
        } else {
            tvTurnBanner.text = "⏳ ХОД СОПЕРНИКА$timerSuffix"
            tvTurnBanner.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
        }
    }

    private fun updateBattleUi() {
        val myLeft = myBoard.remainingOwnShips()
        val enemyLeft = (Board.STANDARD_FLEET.size - enemyBoard.sunkEnemyShipsCount).coerceAtLeast(0)
        val modeLabel = when (gameMode) {
            GameMode.BOT -> "Бот"
            GameMode.ONLINE -> "Онлайн"
            GameMode.LOCAL_NET -> transport?.label ?: "Сеть"
        }
        tvBattleStats.text = "${currentPlayerName()}: $myLeft  |  $remoteName: $enemyLeft  ($modeLabel)"
        enemyBoardView.highlightActiveTurn = (!gameOver && myTurn)

        if (!gameOver) {
            updateTurnBannerOnly()
            pulseView(tvTurnBanner)
        }
        myBoardView.invalidate()
        enemyBoardView.invalidate()
    }

    private fun finishGame(won: Boolean, onlineReason: String = "", onlinePointsOverride: Int = -1) {
        gameOver = true
        mainHandler.removeCallbacks(onlineTurnTicker)
        enemyBoardView.highlightActiveTurn = false
        tvTurnBanner.text = if (won) "🏆 ПОБЕДА!" else "💥 ПОРАЖЕНИЕ"
        tvTurnBanner.setTextColor(
            ContextCompat.getColor(this, if (won) R.color.accent_gold else R.color.accent_red)
        )
        updateBattleUi()

        if (won) soundManager.playVictory() else soundManager.playDefeat()

        val modeLabel = when (gameMode) {
            GameMode.BOT -> "Бот"
            GameMode.ONLINE -> "Онлайн"
            GameMode.LOCAL_NET -> transport?.label ?: "Сеть"
        }
        val localPoints = tournamentStore.recordMatch(
            myName = currentPlayerName(),
            opponentName = remoteName,
            mode = modeLabel,
            won = won,
            myShipsSunkByEnemy = myBoard.sunkOwnShips(),
            enemyShipsSunkByMe = enemyBoard.sunkEnemyShipsCount,
            myShotsFired = myShotsFired,
            myShotsHit = myShotsHit,
            enemyShotsFired = enemyShotsFired,
            enemyShotsHit = enemyShotsHit
        )
        val earnedPoints = if (onlinePointsOverride >= 0) onlinePointsOverride else localPoints
        val acc = if (myShotsFired > 0) (myShotsHit * 100) / myShotsFired else 0

        val reasonLine = if (onlineReason.isNotBlank()) "$onlineReason\n\n" else ""
        val summary = if (won) {
            "${reasonLine}Вы победили капитана $remoteName!\nТочность: $acc%\nОчки в турнир: +$earnedPoints"
        } else {
            "${reasonLine}Капитан $remoteName оказался сильнее.\nПотоплено врагов: ${enemyBoard.sunkEnemyShipsCount}/10\nТочность: $acc%\nОчки в турнир: +$earnedPoints"
        }

        AlertDialog.Builder(this)
            .setTitle(if (won) "🏆 Победа в сражении!" else "💥 Бой завершён")
            .setMessage(summary)
            .setCancelable(false)
            .setPositiveButton("Реванш") { _, _ ->
                soundManager.playRadar()
                when (gameMode) {
                    GameMode.BOT -> {
                        botAI.reset()
                        startPlacementPhase()
                    }
                    GameMode.LOCAL_NET -> {
                        myRematchRequested = true
                        transport?.send(NetMessage.Rematch)
                        if (opponentRematchRequested) {
                            startPlacementPhase()
                        } else {
                            tvTurnBanner.text = "Ждём согласия на реванш..."
                        }
                    }
                    GameMode.ONLINE -> {
                        myRematchRequested = true
                        onlineClient.requestRematch()
                        tvTurnBanner.text = "Ждём согласия на реванш..."
                    }
                }
            }
            .setNeutralButton("Турнир") { _, _ ->
                soundManager.playClick()
                if (gameMode == GameMode.ONLINE) onlineClient.leaveRoomOrMatch()
                cleanupAllConnections()
                refreshProfileAndSoundUi()
                leaderboardTab = if (gameMode == GameMode.ONLINE) LeaderboardTab.ONLINE else LeaderboardTab.LOCAL
                openLeaderboard()
            }
            .setNegativeButton("В меню") { _, _ ->
                soundManager.playClick()
                if (gameMode == GameMode.ONLINE) onlineClient.leaveRoomOrMatch()
                cleanupAllConnections()
                refreshProfileAndSoundUi()
                showScreen(Screen.MENU)
                animateMenuEntrance()
            }
            .show()
    }

    // --- Helpers ---

    private fun confirmExitToMenu() {
        AlertDialog.Builder(this)
            .setTitle("Выйти в меню?")
            .setMessage("Текущая партия и соединение будут закрыты.")
            .setPositiveButton("Выйти") { _, _ ->
                soundManager.playClick()
                if (gameMode == GameMode.ONLINE) {
                    onlineClient.leaveRoomOrMatch()
                } else {
                    transport?.send(NetMessage.Disconnect)
                }
                cleanupAllConnections()
                refreshProfileAndSoundUi()
                showScreen(Screen.MENU)
                animateMenuEntrance()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showScreen(screen: Screen) {
        currentScreen = screen
        val mapping = listOf(
            Pair(Screen.MENU, screenMenu),
            Pair(Screen.ONLINE, screenOnline),
            Pair(Screen.LOBBY, screenLobby),
            Pair(Screen.PLACEMENT, screenPlacement),
            Pair(Screen.BATTLE, screenBattle),
            Pair(Screen.LEADERBOARD, screenLeaderboard)
        )
        for ((target, view) in mapping) {
            if (target == screen) {
                view.alpha = 0f
                view.visibility = View.VISIBLE
                view.animate().alpha(1f).setDuration(200L).start()
            } else {
                view.visibility = View.GONE
            }
        }
    }

    private fun cleanupAllConnections() {
        mainHandler.removeCallbacksAndMessages(null)
        wifiHelper.stopPending()
        btHelper.stopPending()
        transport?.close()
        transport = null
        onlineClient.disconnect()
        lobbyMode = LobbyMode.NONE
        unregisterBtReceiver()
    }

    @SuppressLint("MissingPermission")
    private fun unregisterBtReceiver() {
        if (btReceiverRegistered) {
            try {
                unregisterReceiver(btReceiver)
            } catch (_: Exception) {
            }
            btReceiverRegistered = false
        }
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
            ) {
                bluetoothAdapter?.cancelDiscovery()
            }
        } catch (_: Exception) {
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        cleanupAllConnections()
        soundManager.release()
    }
}
