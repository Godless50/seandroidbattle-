package ru.seabattle.lan

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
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
import ru.seabattle.lan.model.Board
import ru.seabattle.lan.model.BotAI
import ru.seabattle.lan.model.ShotOutcome
import ru.seabattle.lan.network.BluetoothHelper
import ru.seabattle.lan.network.DiscoveredHost
import ru.seabattle.lan.network.GameTransport
import ru.seabattle.lan.network.NetMessage
import ru.seabattle.lan.network.TransportListener
import ru.seabattle.lan.network.WifiManagerHelper
import ru.seabattle.lan.ui.BoardView

class MainActivity : AppCompatActivity(), TransportListener {

    private enum class Screen { MENU, LOBBY, PLACEMENT, BATTLE }
    private enum class LobbyMode { NONE, WIFI_HOST, WIFI_CLIENT, BT_HOST, BT_CLIENT }

    // Views
    private lateinit var screenMenu: View
    private lateinit var screenLobby: View
    private lateinit var screenPlacement: View
    private lateinit var screenBattle: View

    private lateinit var tvLobbyTitle: TextView
    private lateinit var tvLobbyStatus: TextView
    private lateinit var layoutManualIp: LinearLayout
    private lateinit var etManualIp: EditText
    private lateinit var btnLobbyAction: MaterialButton
    private lateinit var tvListHeader: TextView
    private lateinit var listLobbyDevices: ListView

    private lateinit var tvPlacementHint: TextView
    private lateinit var placementBoardView: BoardView
    private lateinit var btnRotateShip: MaterialButton
    private lateinit var btnReadyBattle: MaterialButton

    private lateinit var tvTurnBanner: TextView
    private lateinit var tvBattleStats: TextView
    private lateinit var enemyBoardView: BoardView
    private lateinit var myBoardView: BoardView

    // Game & network state
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wifiHelper = WifiManagerHelper()
    private val btHelper = BluetoothHelper()
    private var transport: GameTransport? = null
    private var isBotMode = false
    private var isHost = true
    private var lobbyMode = LobbyMode.NONE
    private var remoteName = "Соперник"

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

    // Discovery lists
    private val discoveredWifiHosts = mutableListOf<DiscoveredHost>()
    private val discoveredBtDevices = mutableListOf<BluetoothDevice>()
    private lateinit var listAdapter: ArrayAdapter<String>
    private var btReceiverRegistered = false
    private var pendingBtAction: (() -> Unit)? = null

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
                        tvLobbyStatus.text = "Поиск завершён. Выберите устройство соперника или нажмите «Искать снова»."
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val root = findViewById<View>(R.id.rootContainer)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        bindViews()
        setupListeners()
        showScreen(Screen.MENU)
    }

    private fun bindViews() {
        screenMenu = findViewById(R.id.screenMenu)
        screenLobby = findViewById(R.id.screenLobby)
        screenPlacement = findViewById(R.id.screenPlacement)
        screenBattle = findViewById(R.id.screenBattle)

        tvLobbyTitle = findViewById(R.id.tvLobbyTitle)
        tvLobbyStatus = findViewById(R.id.tvLobbyStatus)
        layoutManualIp = findViewById(R.id.layoutManualIp)
        etManualIp = findViewById(R.id.etManualIp)
        btnLobbyAction = findViewById(R.id.btnLobbyAction)
        tvListHeader = findViewById(R.id.tvListHeader)
        listLobbyDevices = findViewById(R.id.listLobbyDevices)

        tvPlacementHint = findViewById(R.id.tvPlacementHint)
        placementBoardView = findViewById(R.id.placementBoardView)
        btnRotateShip = findViewById(R.id.btnRotateShip)
        btnReadyBattle = findViewById(R.id.btnReadyBattle)

        tvTurnBanner = findViewById(R.id.tvTurnBanner)
        tvBattleStats = findViewById(R.id.tvBattleStats)
        enemyBoardView = findViewById(R.id.enemyBoardView)
        myBoardView = findViewById(R.id.myBoardView)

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
        findViewById<MaterialButton>(R.id.btnWifiHost).setOnClickListener { openWifiHost() }
        findViewById<MaterialButton>(R.id.btnWifiJoin).setOnClickListener { openWifiClient() }
        findViewById<MaterialButton>(R.id.btnBtHost).setOnClickListener {
            withBluetoothReady { openBtHost() }
        }
        findViewById<MaterialButton>(R.id.btnBtJoin).setOnClickListener {
            withBluetoothReady { openBtClient() }
        }
        findViewById<MaterialButton>(R.id.btnPlayBot).setOnClickListener {
            cleanupConnections()
            isBotMode = true
            isHost = true
            remoteName = "Бот"
            botAI.reset()
            startPlacementPhase()
        }

        findViewById<MaterialButton>(R.id.btnLobbyBack).setOnClickListener {
            cleanupConnections()
            showScreen(Screen.MENU)
        }

        findViewById<MaterialButton>(R.id.btnConnectIp).setOnClickListener {
            val raw = etManualIp.text.toString().trim()
            if (raw.isEmpty()) {
                toast("Введите IP-адрес хоста")
                return@setOnClickListener
            }
            val parts = raw.split(":")
            val ip = parts[0]
            val port = parts.getOrNull(1)?.toIntOrNull() ?: WifiManagerHelper.DEFAULT_TCP_PORT
            tvLobbyStatus.text = "Подключение к $ip:$port..."
            wifiHelper.connectToHost(ip, port, deviceDisplayName(), this)
        }

        listLobbyDevices.setOnItemClickListener { _, _, position, _ ->
            when (lobbyMode) {
                LobbyMode.WIFI_CLIENT -> {
                    val host = discoveredWifiHosts.getOrNull(position) ?: return@setOnItemClickListener
                    tvLobbyStatus.text = "Подключение к ${host.name} (${host.ip})..."
                    wifiHelper.connectToHost(host.ip, host.port, deviceDisplayName(), this)
                }
                LobbyMode.BT_CLIENT -> {
                    val device = discoveredBtDevices.getOrNull(position) ?: return@setOnItemClickListener
                    val adapter = bluetoothAdapter ?: return@setOnItemClickListener
                    tvLobbyStatus.text = "Подключение по Bluetooth..."
                    btHelper.connectToDevice(adapter, device, deviceDisplayName(), this)
                }
                else -> Unit
            }
        }

        placementBoardView.onCellClick = { x, y ->
            if (!myReady) {
                val nextIndex = myBoard.ships.size
                if (nextIndex < Board.STANDARD_FLEET.size) {
                    val len = Board.STANDARD_FLEET[nextIndex]
                    if (myBoard.placeShip(x, y, len, placeHorizontal)) {
                        updatePlacementUi()
                    } else {
                        toast("Нельзя поставить здесь (корабли не должны касаться)")
                    }
                }
            }
        }

        btnRotateShip.setOnClickListener {
            placeHorizontal = !placeHorizontal
            updatePlacementUi()
        }

        findViewById<MaterialButton>(R.id.btnRandomFleet).setOnClickListener {
            if (!myReady) {
                myBoard.randomizeFleet()
                updatePlacementUi()
            }
        }

        findViewById<MaterialButton>(R.id.btnClearFleet).setOnClickListener {
            if (!myReady) {
                myBoard.clear()
                updatePlacementUi()
            }
        }

        btnReadyBattle.setOnClickListener {
            if (!myBoard.isFleetComplete()) return@setOnClickListener
            myReady = true
            btnReadyBattle.isEnabled = false
            if (isBotMode) {
                opponentReady = true
                startBattlePhase()
            } else {
                tvPlacementHint.text = if (opponentReady) {
                    "Оба игрока готовы! Начинаем..."
                } else {
                    "Вы готовы! Ждём, пока соперник расставит корабли..."
                }
                transport?.send(NetMessage.Ready)
                if (opponentReady) {
                    startBattlePhase()
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnPlacementExit).setOnClickListener {
            confirmExitToMenu()
        }

        findViewById<MaterialButton>(R.id.btnBattleExit).setOnClickListener {
            confirmExitToMenu()
        }

        enemyBoardView.onCellClick = { x, y ->
            handlePlayerShot(x, y)
        }
    }

    // --- Wi-Fi Lobby ---

    private fun openWifiHost() {
        cleanupConnections()
        isBotMode = false
        lobbyMode = LobbyMode.WIFI_HOST
        showScreen(Screen.LOBBY)
        tvLobbyTitle.text = "Wi-Fi: Создать игру"
        tvLobbyStatus.text = "Запуск сервера..."
        layoutManualIp.visibility = View.GONE
        btnLobbyAction.visibility = View.GONE
        tvListHeader.visibility = View.GONE
        listLobbyDevices.visibility = View.GONE

        wifiHelper.startHost(
            deviceName = deviceDisplayName(),
            onPortReady = { ip, port ->
                runOnUiThread {
                    tvLobbyStatus.text = "Ожидание игрока в одной Wi-Fi сети...

Ваш IP: $ip:$port
(Второй телефон найдёт игру автоматически или сможет ввести этот IP)"
                }
            },
            listener = this
        )
    }

    private fun openWifiClient() {
        cleanupConnections()
        isBotMode = false
        lobbyMode = LobbyMode.WIFI_CLIENT
        discoveredWifiHosts.clear()
        listAdapter.clear()
        showScreen(Screen.LOBBY)
        tvLobbyTitle.text = "Wi-Fi: Поиск игры"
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
                    tvLobbyStatus.text = "Ищем игры в локальной Wi-Fi сети... (на втором телефоне нажмите «Создать игру»)"
                } else {
                    tvLobbyStatus.text = "Найдено игр: ${hosts.size}. Нажмите на игру для подключения."
                    listAdapter.addAll(hosts.map { "${it.name}  —  ${it.ip}:${it.port}" })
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
        cleanupConnections()
        val adapter = bluetoothAdapter ?: return
        isBotMode = false
        lobbyMode = LobbyMode.BT_HOST
        showScreen(Screen.LOBBY)
        tvLobbyTitle.text = "Bluetooth: Создать игру"
        tvLobbyStatus.text = "Ожидание подключения по Bluetooth...
Имя устройства: ${adapter.name ?: deviceDisplayName()}"
        layoutManualIp.visibility = View.GONE
        tvListHeader.visibility = View.GONE
        listLobbyDevices.visibility = View.GONE
        btnLobbyAction.visibility = View.VISIBLE
        btnLobbyAction.text = "Сделать телефон видимым (5 мин)"
        btnLobbyAction.setOnClickListener {
            val discoverableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
            }
            startActivity(discoverableIntent)
        }

        btHelper.startHost(adapter, deviceDisplayName(), this)
    }

    @SuppressLint("MissingPermission")
    private fun openBtClient() {
        cleanupConnections()
        val adapter = bluetoothAdapter ?: return
        isBotMode = false
        lobbyMode = LobbyMode.BT_CLIENT
        discoveredBtDevices.clear()
        showScreen(Screen.LOBBY)
        tvLobbyTitle.text = "Bluetooth: Найти игрока"
        tvLobbyStatus.text = "Выберите сопряжённое устройство или дождитесь обнаружения нового..."
        layoutManualIp.visibility = View.GONE
        tvListHeader.visibility = View.VISIBLE
        tvListHeader.text = "Bluetooth-устройства (нажмите для подключения):"
        listLobbyDevices.visibility = View.VISIBLE
        btnLobbyAction.visibility = View.VISIBLE
        btnLobbyAction.text = "Искать устройства рядом"
        btnLobbyAction.setOnClickListener { startBtScan(adapter) }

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
            "$name$tag
${dev.address}"
        }
        listAdapter.addAll(items)
        listAdapter.notifyDataSetChanged()
    }

    // --- TransportListener ---

    override fun onConnected(transport: GameTransport, isHost: Boolean) {
        runOnUiThread {
            this.transport = transport
            this.isHost = isHost
            this.lobbyMode = LobbyMode.NONE
            unregisterBtReceiver()
            toast("Подключено (${transport.label})")
            startPlacementPhase()
        }
    }

    override fun onMessage(message: NetMessage) {
        runOnUiThread {
            when (message) {
                is NetMessage.Hello -> {
                    remoteName = message.name
                    updateBattleUi()
                }
                NetMessage.Ready -> {
                    opponentReady = true
                    if (myReady) {
                        startBattlePhase()
                    } else {
                        tvPlacementHint.text = "Соперник уже готов! Завершите расстановку флота."
                    }
                }
                is NetMessage.Shot -> {
                    handleIncomingShot(message.x, message.y)
                }
                is NetMessage.ShotResult -> {
                    handleShotResult(message.x, message.y, message.outcome, message.sunkCells)
                }
                NetMessage.Rematch -> {
                    opponentRematchRequested = true
                    if (myRematchRequested) {
                        startPlacementPhase()
                    } else {
                        toast("$remoteName предлагает реванш!")
                    }
                }
                NetMessage.Disconnect -> {
                    onDisconnected("Соперник вышел из игры")
                }
            }
        }
    }

    override fun onDisconnected(reason: String) {
        runOnUiThread {
            if (isBotMode || transport == null) return@runOnUiThread
            cleanupConnections()
            toast(reason)
            showScreen(Screen.MENU)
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
        myBoard.clear()
        enemyBoard.clear()
        myReady = false
        opponentReady = false
        waitingShotResult = false
        gameOver = false
        myRematchRequested = false
        opponentRematchRequested = false
        placeHorizontal = true

        showScreen(Screen.PLACEMENT)
        updatePlacementUi()
    }

    private fun updatePlacementUi() {
        placementBoardView.invalidate()
        val idx = myBoard.ships.size
        val dirText = if (placeHorizontal) "горизонтально" else "вертикально"
        btnRotateShip.text = if (placeHorizontal) "Повернуть (→)" else "Повернуть (↓)"
        if (idx < Board.STANDARD_FLEET.size) {
            val len = Board.STANDARD_FLEET[idx]
            tvPlacementHint.text = "Корабль ${idx + 1}/10: $len-палубный ($dirText)"
            btnReadyBattle.isEnabled = false
        } else {
            tvPlacementHint.text = "Флот готов! Нажмите «Готов к бою!»"
            btnReadyBattle.isEnabled = !myReady
        }
    }

    // --- Battle Phase ---

    private fun startBattlePhase() {
        gameOver = false
        waitingShotResult = false
        myTurn = isHost
        showScreen(Screen.BATTLE)
        updateBattleUi()
    }

    private fun handlePlayerShot(x: Int, y: Int) {
        if (gameOver || !myTurn || waitingShotResult) return
        if (!enemyBoard.canShootAt(x, y)) return

        if (isBotMode) {
            val (outcome, sunkCells) = botAI.board.receiveShot(x, y)
            handleShotResult(x, y, outcome, sunkCells)
        } else {
            waitingShotResult = true
            transport?.send(NetMessage.Shot(x, y))
        }
    }

    private fun handleIncomingShot(x: Int, y: Int) {
        if (gameOver) return
        val (outcome, sunkCells) = myBoard.receiveShot(x, y)
        transport?.send(NetMessage.ShotResult(x, y, outcome, sunkCells))
        myBoardView.invalidate()

        if (myBoard.allOwnShipsSunk()) {
            finishGame(won = false)
            return
        }
        if (outcome == ShotOutcome.MISS) {
            myTurn = true
        }
        updateBattleUi()
    }

    private fun handleShotResult(
        x: Int,
        y: Int,
        outcome: ShotOutcome,
        sunkCells: List<Pair<Int, Int>>
    ) {
        waitingShotResult = false
        enemyBoard.applyRemoteShotResult(x, y, outcome, sunkCells)
        enemyBoardView.invalidate()

        if (enemyBoard.sunkEnemyShipsCount >= Board.STANDARD_FLEET.size) {
            finishGame(won = true)
            return
        }

        if (outcome == ShotOutcome.MISS) {
            myTurn = false
            updateBattleUi()
            if (isBotMode) {
                scheduleBotTurn()
            }
        } else {
            // HIT or SUNK keeps the turn!
            myTurn = true
            updateBattleUi()
        }
    }

    private fun scheduleBotTurn() {
        mainHandler.postDelayed({
            if (!isBotMode || gameOver || myTurn) return@postDelayed
            val (bx, by) = botAI.chooseShot(myBoard)
            val (outcome, _) = myBoard.receiveShot(bx, by)
            botAI.recordOutcome(bx, by, outcome)
            myBoardView.invalidate()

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
        }, 550)
    }

    private fun updateBattleUi() {
        val myLeft = myBoard.remainingOwnShips()
        val enemyLeft = (Board.STANDARD_FLEET.size - enemyBoard.sunkEnemyShipsCount).coerceAtLeast(0)
        val modeLabel = if (isBotMode) "Бот" else (transport?.label ?: "Сеть")
        tvBattleStats.text = "Ваши: $myLeft  |  $remoteName: $enemyLeft  ($modeLabel)"

        if (gameOver) return
        if (myTurn) {
            tvTurnBanner.text = "ВАШ ХОД"
            tvTurnBanner.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
        } else {
            tvTurnBanner.text = "ХОД СОПЕРНИКА..."
            tvTurnBanner.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
        }
        myBoardView.invalidate()
        enemyBoardView.invalidate()
    }

    private fun finishGame(won: Boolean) {
        gameOver = true
        tvTurnBanner.text = if (won) "ПОБЕДА!" else "ПОРАЖЕНИЕ"
        tvTurnBanner.setTextColor(
            ContextCompat.getColor(this, if (won) R.color.accent_green else R.color.accent_red)
        )
        updateBattleUi()

        AlertDialog.Builder(this)
            .setTitle(if (won) "Победа!" else "Флот потоплен")
            .setMessage(if (won) "Вы уничтожили все корабли соперника." else "Соперник потопил все ваши корабли.")
            .setCancelable(false)
            .setPositiveButton("Реванш") { _, _ ->
                if (isBotMode) {
                    botAI.reset()
                    startPlacementPhase()
                } else {
                    myRematchRequested = true
                    transport?.send(NetMessage.Rematch)
                    if (opponentRematchRequested) {
                        startPlacementPhase()
                    } else {
                        tvTurnBanner.text = "Ждём согласия на реванш..."
                    }
                }
            }
            .setNegativeButton("В меню") { _, _ ->
                cleanupConnections()
                showScreen(Screen.MENU)
            }
            .show()
    }

    // --- Helpers ---

    private fun confirmExitToMenu() {
        AlertDialog.Builder(this)
            .setTitle("Выйти в меню?")
            .setMessage("Текущая партия и соединение будут закрыты.")
            .setPositiveButton("Выйти") { _, _ ->
                transport?.send(NetMessage.Disconnect)
                cleanupConnections()
                showScreen(Screen.MENU)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showScreen(screen: Screen) {
        screenMenu.visibility = if (screen == Screen.MENU) View.VISIBLE else View.GONE
        screenLobby.visibility = if (screen == Screen.LOBBY) View.VISIBLE else View.GONE
        screenPlacement.visibility = if (screen == Screen.PLACEMENT) View.VISIBLE else View.GONE
        screenBattle.visibility = if (screen == Screen.BATTLE) View.VISIBLE else View.GONE
    }

    private fun cleanupConnections() {
        mainHandler.removeCallbacksAndMessages(null)
        wifiHelper.stopPending()
        btHelper.stopPending()
        transport?.close()
        transport = null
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

    private fun deviceDisplayName(): String = Build.MODEL ?: "Android"

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        cleanupConnections()
    }
}
