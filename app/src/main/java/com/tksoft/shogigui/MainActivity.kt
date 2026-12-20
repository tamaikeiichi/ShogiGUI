package com.tksoft.shogigui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.draggable
import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.*
import android.widget.Toast
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import com.tksoft.shogigui.ui.theme.ShogiGUITheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.util.Log
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private var rootNode: KifuNode? = null
    private var savedSenteName: String = senteColorName
    private var savedGoteName: String = goteColorName
    private var savedGameResult: String = ""
    private val resumeCount = mutableIntStateOf(0)
    // 他アプリの共有ボタン (ACTION_SEND) で受け取った棋譜テキスト。読み込んだら null に戻す
    private val sharedKifuText = mutableStateOf<String?>(null)
    // 他アプリの共有ボタンで受け取った画像 (盤のスクショや写真)。読み込んだら null に戻す
    private val sharedImageUri = mutableStateOf<Uri?>(null)

    // 画面が裏に回るときに棋譜を保存する処理（解析で付いた評価値は指し手のたびの保存に含まれないため）
    private var saveOnStop: (() -> Unit)? = null
    // 画面が裏に回るときに探索を止める処理（裏で全コアを使い続けて他のアプリを重くしないため）
    private var stopSearchOnStop: (() -> Unit)? = null
    // 画面が裏に回っている間 true。表に戻ったら止めた探索をやり直す
    private val isInBackground = mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        isInBackground.value = false
    }

    override fun onResume() {
        super.onResume()
        resumeCount.intValue++
    }

    override fun onStop() {
        saveOnStop?.invoke()
        isInBackground.value = true
        stopSearchOnStop?.invoke()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        // 履歴 (最近使ったアプリ) からの再起動では同じ共有インテントが再送されるので無視する
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.type?.startsWith("image/") == true) {
            @Suppress("DEPRECATION")
            val uri = if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            if (uri != null) sharedImageUri.value = uri
            return
        }
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (!text.isNullOrBlank()) sharedKifuText.value = text
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // エッジ ツー エッジ表示。androidx の enableEdgeToEdge() は旧バージョン向けに非推奨 API
        // (Window.setStatusBarColor 等) を呼び Play Console で警告されるため、バーの色・カットアウトは
        // テーマ (res/values*/themes.xml) で指定し、ここではレイアウトとアイコンの明暗だけを設定する
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val prefs = getSharedPreferences("kifu_prefs", MODE_PRIVATE)
        // 既定エンジンを suisho5 から tsuyou11mini に変えたので、エンジンを選ばずに使っていた
        // 既存ユーザー（何かしら保存済み）は今まで通り suisho5 に固定する
        // 新規ユーザーには既定エンジンを書いておく（書かないと初回起動で保存した棋譜があるため、次回起動時に既存ユーザー扱いになる）
        if (!prefs.contains("selected_engine")) {
            prefs.edit().putString("selected_engine", if (prefs.all.isNotEmpty()) "suisho5" else DEFAULT_ENGINE).apply()
        }
        if (rootNode == null) {
            val saved = prefs.getString("current_tree", null)
            savedSenteName = prefs.getString("sente_name", senteColorName) ?: senteColorName
            savedGoteName = prefs.getString("gote_name", goteColorName) ?: goteColorName
            savedGameResult = prefs.getString("game_result", "") ?: ""
            rootNode = if (saved != null) {
                try { jsonToKifuTree(JSONObject(saved)) }
                catch (e: Exception) { KifuNode(createInitialBoard(), emptyMap(), emptyMap(), Player.SENTE) }
            } else {
                KifuNode(createInitialBoard(), emptyMap(), emptyMap(), Player.SENTE)
            }
        }

        // 表示中の棋譜がどの履歴かを記録していなかった版からの更新時に一度だけ、同じ本譜の履歴を探して引き継ぐ
        // （引き継がないと、最初の自動保存で同じ棋譜が「過去の棋譜」に二重に登録される）
        if (!prefs.getBoolean("history_id_migrated", false)) {
            val edit = prefs.edit().putBoolean("history_id_migrated", true)
            val root = rootNode
            if (!prefs.contains("history_id") && root != null && root.children.isNotEmpty()) {
                KifuHistoryManager.findSameMainLine(this, root)?.let { entry ->
                    edit.putString("history_id", entry.id).putString("game_date", entry.gameDate)
                }
            }
            edit.apply()
        }

        // 画面再生成時に同じ共有インテントを二重に読み込まないよう、初回作成時のみ処理する
        if (savedInstanceState == null) handleShareIntent(intent)

        setContent {
            ShogiGUITheme {
                // uiMode は configChanges で受けるので、ダークモードを切り替えても onCreate は呼ばれない
                val darkTheme = isSystemInDarkTheme()
                LaunchedEffect(darkTheme) {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !darkTheme
                        isAppearanceLightNavigationBars = !darkTheme
                    }
                }
                val initialNode by remember { mutableStateOf(rootNode!!) }
                var currentNode by remember { mutableStateOf(initialNode) }

                // --- 状態管理 ---
                var resetKey by remember { mutableIntStateOf(0) }
                var pvBranchPath by remember { mutableStateOf<List<KifuNode>?>(null) }
                val isOnMainLine = remember(currentNode, pvBranchPath) {
                    if (pvBranchPath != null) false
                    else {
                        var p: KifuNode? = currentNode
                        var onMain = true
                        while (p?.parent != null) {
                            val parent = p.parent!!
                            if (parent.children.firstOrNull { !it.isPvBranch } != p) { onMain = false; break }
                            p = parent
                        }
                        onMain
                    }
                }
                val currentPath = remember(currentNode, initialNode, pvBranchPath, resetKey) {
                    val path = mutableListOf<KifuNode>()
                    val pvPath = pvBranchPath
                    if (pvPath != null && pvPath.isNotEmpty()) {
                        val backward = mutableListOf<KifuNode>()
                        var p: KifuNode? = pvPath[0].parent
                        while (p != null) { backward.add(0, p); p = p.parent }
                        path.addAll(backward)
                        path.addAll(pvPath)
                    } else {
                        var p: KifuNode? = currentNode
                        while (p != null) { path.add(0, p); p = p.parent }
                        var c = currentNode.children.firstOrNull()
                        while (c != null) { path.add(c); c = c.continuationChild() ?: c.children.firstOrNull() }
                    }
                    path
                }

                // 局面編集中なら編集中の局面（null なら通常の表示）。編集中はルールに関係なく駒を動かせる
                var editState by remember { mutableStateOf<PositionEditState?>(null) }
                val editing = editState
                val boardState = editing?.board ?: currentNode.board
                // 駒を動かすアニメーション (局面編集・検討)。メニューの一番下で切り替える
                var animatePieces by remember { mutableStateOf(prefs.getBoolean("animate_pieces", true)) }
                // 検討で 1 手進めた・戻したときも、局面編集と同じように駒を動かして見せる
                val shownNode = remember { arrayOfNulls<KifuNode>(1) }
                val reviewMotion = remember(currentNode) {
                    nodeMotion(shownNode[0], currentNode, nextMotionId()).also { shownNode[0] = currentNode }
                }
                val boardMotion = if (!animatePieces) null else if (editing != null) editing.motion else reviewMotion
                val senteHand = editing?.senteHand ?: currentNode.senteHand
                val goteHand = editing?.goteHand ?: currentNode.goteHand
                val currentPlayer = editing?.turn ?: currentNode.currentPlayer

                var isBoardFlipped by remember { mutableStateOf(false) }
                var isAutoAnalysis by remember { mutableStateOf(false) }
                val pvList = remember { mutableStateMapOf<Int, String>() }
                val pvUsiList = remember { mutableStateMapOf<Int, List<String>>() }
                var pinnedPvList by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
                var pinnedPvUsiList by remember { mutableStateOf<Map<Int, List<String>>>(emptyMap()) }
                // 解析結果は局面（ノード）ごとに保持する。手数で持つと別の手順の同じ手数の結果が表示されてしまう
                val analysisHistory = remember { mutableStateMapOf<KifuNode, Map<Int, String>>() }
                val analysisUsiHistory = remember { mutableStateMapOf<KifuNode, Map<Int, List<String>>>() }

                // 「最終手を削除」「分岐を削除」を元に戻すための履歴（両方を削除した順に1本で持ち、新しいものが末尾）。
                // アプリを閉じると消える
                val deletions = remember { mutableStateListOf<Deletion>() }
                // 別の棋譜を開いたら、前の棋譜の削除履歴は捨てる
                val treeRoot = getRootNode(currentNode)
                LaunchedEffect(treeRoot) {
                    deletions.removeAll { d -> d.nodes.any { getRootNode(it.parent) !== treeRoot } }
                }

                var bestmoveReceived by remember { mutableStateOf(false) }
                var humanPlayer by remember { mutableStateOf<Player?>(null) }

                var selectedSquare by remember { mutableStateOf<Pair<Int, Int>?>(null) }
                var selectedHandPiece by remember { mutableStateOf<Pair<Player, PieceType>?>(null) }
                var promotionPendingBy by remember { mutableStateOf<PendingMove?>(null) }
                
                var showMenu by remember { mutableStateOf(false) }
                var isAnalysisMode by remember { mutableStateOf(false) }
                var isEngineReady by remember { mutableStateOf(false) }

                // 棋譜解析中は画面を消さない（放置して解析させることが多いため）
                DisposableEffect(isAutoAnalysis) {
                    if (isAutoAnalysis) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                }

                var analysisTimeMs by remember { mutableLongStateOf(prefs.getLong("analysis_time", 150L)) }
                var multiPvCount by remember { mutableIntStateOf(prefs.getInt("multi_pv", 3)) }
                // 端末のコア数に合わせる（デフォルトは最大コア数 - 1）
                val maxThreads = remember { Runtime.getRuntime().availableProcessors().coerceAtLeast(1) }
                var threadCount by remember {
                    mutableIntStateOf(
                        prefs.getInt("thread_count", (maxThreads - 1).coerceAtLeast(1)).coerceIn(1, maxThreads)
                    )
                }
                // 画面のレイアウト。auto は画面の大きさと縦横比から選ぶ (portrait / square / landscape)
                var layoutMode by remember { mutableStateOf(prefs.getString("layout_mode", LAYOUT_AUTO) ?: LAYOUT_AUTO) }
                // 解析中に実戦の次の手（本譜で実際に指した手）を矢印で表示するか
                var showNextMoveArrow by remember { mutableStateOf(prefs.getBoolean("show_next_move_arrow", true)) }
                var showSettingsDialog by remember { mutableStateOf(false) }
                var showLicenses by remember { mutableStateOf(false) }
                var showHistoryDialog by remember { mutableStateOf(false) }
                var selectedPvRank by remember { mutableStateOf<Int?>(null) }
                var editingPlayerMark by remember { mutableStateOf<String?>(null) }
                val coroutineScope = rememberCoroutineScope()

                var kifuIoMessage by remember { mutableStateOf<String?>(null) }
                val exportKifuLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/zip")
                ) { uri: Uri? ->
                    if (uri != null) {
                        coroutineScope.launch {
                            val count = withContext(Dispatchers.IO) {
                                KifuHistoryManager.exportAllToUri(this@MainActivity, uri)
                            }
                            kifuIoMessage = getString(R.string.kifu_export_success, count)
                        }
                    }
                }
                val importKifuLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri: Uri? ->
                    if (uri != null) {
                        coroutineScope.launch {
                            val result = withContext(Dispatchers.IO) {
                                KifuHistoryManager.importFromUri(this@MainActivity, uri)
                            }
                            kifuIoMessage = buildString {
                                append(getString(R.string.kifu_import_success, result.imported))
                                if (result.skipped > 0) append(getString(R.string.kifu_import_skipped_suffix, result.skipped))
                            }
                        }
                    }
                }

                var senteName by remember { mutableStateOf(savedSenteName) }
                var goteName by remember { mutableStateOf(savedGoteName) }
                var gameResult by remember { mutableStateOf(savedGameResult) }
                var gameDate by remember { mutableStateOf(prefs.getString("game_date", null)) }
                // 表示中の棋譜が保存されている「過去の棋譜」の id。まだ1手も指していない新しい棋譜なら null
                var historyId by remember { mutableStateOf(prefs.getString("history_id", null)) }

                // 棋譜を保存する。指し手・分岐削除・対局者名の変更などのたびに呼ばれ、「過去の棋譜」にも同じ内容を保存する
                val saveKifu = { node: KifuNode ->
                    val root = getRootNode(node)
                    val json = kifuTreeToJson(root).toString()
                    prefs.edit().putString("current_tree", json).apply()
                    if (historyId != null || root.children.isNotEmpty()) {
                        val id = historyId ?: KifuHistoryManager.newId().also {
                            historyId = it
                            prefs.edit().putString("history_id", it).apply()
                        }
                        KifuHistoryManager.saveOrUpdateAsync(
                            this@MainActivity, id, json, senteName, goteName, gameResult, gameDate,
                            KifuHistoryManager.countMainLineMoves(root)
                        )
                    }
                }
                
                var selectedEngine by remember { mutableStateOf(prefs.getString("selected_engine", DEFAULT_ENGINE) ?: DEFAULT_ENGINE) }
                var engine by remember { mutableStateOf<UsiEngineInterface>(
                    createEngine(this@MainActivity, selectedEngine)
                ) }
                // エンジンのプロセスが落ちて起動し直した回数（準備完了で 0 に戻す）
                var engineCrashRestarts by remember { mutableIntStateOf(0) }
                var engineOutput by remember { mutableStateOf(getString(R.string.engine_waiting)) }
                // USI の "id name" で通知されたエンジン名と、準備完了時に一時表示する名前
                var engineIdName by remember { mutableStateOf<String?>(null) }
                var engineReadyToast by remember { mutableStateOf<String?>(null) }
                var engineReadyBanner by remember { mutableStateOf<Int?>(null) }

                // 局面を切り替えると "stop" を送って新しく探索させるが、エンジンは前の探索の info と bestmove を
                // その後も出力する。それを新しい局面の結果として扱わないよう、"go" の数と bestmove の数を数え、
                // 新しい "go" より前の探索の出力（その探索の bestmove まで）は読み捨てる。
                // 出力はメインスレッドで順に処理されるので、カウンタもメインスレッドだけで読み書きする
                val searchCounter = remember { object { var pending = 0; var ignore = 0 } }
                // 増やすと、解析・対局中の探索を今の局面でやり直す（設定の変更をすぐ反映させるため）
                var searchRestartKey by remember { mutableIntStateOf(0) }
                val sendGo: (String) -> Unit = { goCommand ->
                    searchCounter.ignore = searchCounter.pending
                    searchCounter.pending++
                    engine.sendCommand(goCommand)
                }
                // 読み捨てる出力なら false
                val acceptEngineLine: (String) -> Boolean = { rawLine ->
                    val line = rawLine.trim()
                    when {
                        line.startsWith("bestmove") -> {
                            searchCounter.pending = (searchCounter.pending - 1).coerceAtLeast(0)
                            if (searchCounter.ignore > 0) { searchCounter.ignore--; false } else true
                        }
                        line.startsWith("info") -> searchCounter.ignore == 0
                        else -> true
                    }
                }

                val processOutput = {
                    rawLine: String,
                    capturedBoard: Map<Pair<Int, Int>, Piece>,
                    capturedTurn: Player,
                    capturedMoveCount: Int,
                    capturedLastTo: Pair<Int, Int>?,
                    capturedNode: KifuNode? ->
                    Log.d("callback_used", "手数=$capturedMoveCount turn=$capturedTurn line=$rawLine")
                    val line = rawLine.trim()
                    Log.d("EngineOutput", line)
                    when {
                        line.startsWith("id name ") -> engineIdName = line.removePrefix("id name ").trim()
                        line == "usiok" -> {
                            engine.sendCommand("setoption name Threads value $threadCount")
                            engine.sendCommand("setoption name MultiPV value $multiPvCount")
                            engineSetupCommands(selectedEngine, filesDir).forEach { engine.sendCommand(it) }
                            engine.sendCommand("isready")
                        }
                        line == ProcessUsiEngine.PROCESS_EXITED -> {
                            // エンジンのプロセスが落ちた（または OS に終了させられた）ので起動し直す。
                            // 起動してすぐ落ち続けるときに繰り返さないよう、準備完了までの再起動は回数を限る
                            isEngineReady = false
                            if (engineCrashRestarts < 3) {
                                engineCrashRestarts++
                                Log.w("EngineDebug", "engine process exited, restarting ($engineCrashRestarts)")
                                engine = createEngine(this@MainActivity, selectedEngine)
                            } else {
                                Log.e("EngineDebug", "engine process keeps exiting, giving up")
                                engineOutput = getString(R.string.engine_crashed)
                            }
                        }
                        line == "readyok" -> {
                            engineCrashRestarts = 0
                            if (!isEngineReady) {
                                engineReadyBanner = engineBannerRes(selectedEngine)
                                engineReadyToast = engineLabel(this@MainActivity, selectedEngine, engineIdName, withCaptions = false)
                            }
                            isEngineReady = true
                        }
                        // 止めた後に遅れて届く info は捨てる。カードだけ更新されると、番号が盤上の矢印とずれてしまう
                        line.startsWith("info") && (isAnalysisMode || isAutoAnalysis || humanPlayer != null) -> {
                            val rank = Regex("multipv (\\d+)").find(line)?.groupValues?.get(1)?.toInt() ?: 1
                            val infoParts = line.split(Regex("\\s+"))
                            val pvIdx = infoParts.indexOf("pv")
                            if (pvIdx >= 0 && pvIdx + 1 < infoParts.size) {
                                pvUsiList[rank] = infoParts.drop(pvIdx + 1)
                            }
                            val parsed = parseInfo(this@MainActivity, line, capturedBoard, capturedTurn, capturedLastTo)

                            if (parsed.isNotEmpty()) {
                                pvList[rank] = parsed
                                engineOutput = pvList.toSortedMap().values.joinToString("\n---\n")
                                if (capturedNode != null) {
                                    analysisHistory[capturedNode] = pvList.toMap()
                                    analysisUsiHistory[capturedNode] = pvUsiList.toMap()
                                }
                                if (rank == 1 && parsed.lines().any { scoreLineRegex.matches(it) }) {
                                    val scoreLine = parsed.lines().find { scoreLineRegex.matches(it) }
                                    val score = scoreLine?.substringBefore(" ")?.toIntOrNull()
                                    if (score != null) capturedNode?.evalScore = score
                                } else if (rank == 1) {
                                    mateWinnerIsSente(this@MainActivity, parsed)?.let { isSenteWin ->
                                        capturedNode?.evalScore = if (isSenteWin) 30000 else -30000
                                    }
                                }
                            }
                        }
                        line.startsWith("bestmove") -> {
                            bestmoveReceived = true
                        }
                    }
                }

                // 解析で付いた評価値（形勢グラフ）を保存する。解析中は局面ごとに保存すると重いので、
                // 解析を止めたときと画面が裏に回るときにまとめて保存する
                SideEffect { saveOnStop = { saveKifu(currentNode) } }

                // 裏に回るときに探索を止め、その bestmove は読み捨てる（対局中に指してしまわないように）。
                // 表に戻ったら今の局面で探索をやり直す
                var searchStoppedInBackground by remember { mutableStateOf(false) }
                SideEffect {
                    stopSearchOnStop = {
                        if (searchCounter.pending > 0) {
                            searchCounter.ignore = searchCounter.pending
                            engine.sendCommand("stop")
                            searchStoppedInBackground = true
                        }
                    }
                }
                LaunchedEffect(isInBackground.value) {
                    if (!isInBackground.value && searchStoppedInBackground) {
                        searchStoppedInBackground = false
                        searchRestartKey++
                    }
                }
                val isAnalyzing = isAnalysisMode || isAutoAnalysis
                LaunchedEffect(isAnalyzing) {
                    if (!isAnalyzing) saveKifu(currentNode)
                }

                LaunchedEffect(currentNode) {
                    // 表示中のPV手順から外れた（手作業で別の手を指した等）ら、固定していた読み筋カードを解除
                    if (pvBranchPath != null && currentNode !in currentPath) {
                        pvBranchPath = null; pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap()
                    }
                    val savedPv = analysisHistory[currentNode]
                    val savedUsi = analysisUsiHistory[currentNode]
                    if (savedPv != null && savedUsi != null) {
                        pvList.clear()
                        pvList.putAll(savedPv)
                        pvUsiList.clear()
                        pvUsiList.putAll(savedUsi)
                        engineOutput = pvList.toSortedMap().values.joinToString("\n---\n")
                    } else if (!(isAnalysisMode || isAutoAnalysis)) {
                        pvList.clear()
                        pvUsiList.clear()
                        engineOutput = ""
                    }
                }

                LaunchedEffect(engine) {
                    val effectId = System.nanoTime()
                    Log.d("EngineDebug", "[$effectId] LaunchedEffect(engine) start engine=$engine resumeCount=${resumeCount.intValue}")
                    delay(1000)
                    isEngineReady = false
                    engineIdName = null
                    searchCounter.pending = 0; searchCounter.ignore = 0
                    engine.onOutputReceived = { rawLine ->
                        runOnUiThread { if (acceptEngineLine(rawLine)) processOutput(rawLine, emptyMap(), Player.SENTE, 0, null, null) }
                    }

                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        copyEngineEvalFiles(selectedEngine, filesDir, assets)
                    }
                    Log.d("EngineDebug", "[$effectId] LaunchedEffect(engine) calling engine.start() engine=$engine")
                    engine.start(filesDir.absolutePath)
                    Log.d("EngineDebug", "[$effectId] LaunchedEffect(engine) engine.start() returned engine=$engine")
                }

                LaunchedEffect(isAutoAnalysis, isAnalysisMode, isEngineReady, currentNode, searchRestartKey) {
                    if (!(isAnalysisMode || isAutoAnalysis) || !isEngineReady) return@LaunchedEffect
                    //engine.sendCommand("stop")  // ← 先にstopを送る
                    val node = currentNode  // ← var不要、currentNodeをそのまま使う

                    val capturedBoard = node.board
                    val capturedTurn = node.currentPlayer
                    val capturedMoveCount = node.moveCount
                    val capturedLastTo = node.lastTo

                    engine.onOutputReceived = { rawLine ->
                        runOnUiThread { if (acceptEngineLine(rawLine)) processOutput(rawLine, capturedBoard, capturedTurn, capturedMoveCount, capturedLastTo, node) }
                    }
                    Log.d("callback_set", "手数=$capturedMoveCount turn=$capturedTurn")
                    engine.sendCommand("stop")
                    bestmoveReceived = false
                    pvList.clear()
                    pvUsiList.clear()

                    // initialNode は起動時のルートのままで、棋譜を読み込むと別の木になるので、局面の実際のルートから
                    // 手順を作る（手順が無いと千日手を判定できない）
                    val posCmd = buildPositionCommand(getRootNode(node), node)
                        ?: boardToSfen(node.board, node.currentPlayer, node.senteHand, node.goteHand)
                            .takeIf { it.isNotEmpty() }?.let { "position sfen $it" }
                    if (posCmd != null) {
                        engine.sendCommand(posCmd)
                        Log.d("posCmd", posCmd)
                        if (isAutoAnalysis) {
                            sendGo("go movetime $analysisTimeMs")
                        } else {
                            sendGo("go infinite")
                        }
                    }

                    // 自動解析：bestmove を受け取ったら即座に次の手へ（タイムアウト付き）
                    if (isAutoAnalysis) {
                        val timeout = analysisTimeMs + 2000L
                        var elapsed = 0L
                        while (!bestmoveReceived && elapsed < timeout && !isInBackground.value) { delay(50); elapsed += 50 }
                        // 裏に回って探索を止めたときは進めず、表に戻ってからこの局面をやり直す
                        if (isInBackground.value) return@LaunchedEffect
                        val next = node.children.firstOrNull()
                        if (next == null) isAutoAnalysis = false
                        else currentNode = next
                    }
                }

                LaunchedEffect(humanPlayer, currentNode, isEngineReady, searchRestartKey) {
                    val hp = humanPlayer ?: return@LaunchedEffect
                    if (!isEngineReady) return@LaunchedEffect
                    if (currentNode.currentPlayer == hp) return@LaunchedEffect
                    val node = currentNode
                    val capturedBoard = node.board
                    val capturedTurn = node.currentPlayer
                    val capturedMoveCount = node.moveCount
                    val capturedLastTo2 = node.lastTo
                    engine.onOutputReceived = { rawLine ->
                        runOnUiThread {
                            if (!acceptEngineLine(rawLine)) return@runOnUiThread
                            processOutput(rawLine, capturedBoard, capturedTurn, capturedMoveCount, capturedLastTo2, node)
                            if (rawLine.trim().startsWith("bestmove") && humanPlayer != null) {
                                val moveStr = rawLine.trim().split(Regex("\\s+")).getOrNull(1)
                                if (moveStr != null && moveStr != "(none)") {
                                    applyUsiMoveToNode(moveStr, node, saveKifu) { currentNode = it }
                                }
                            }
                        }
                    }
                    engine.sendCommand("stop")
                    bestmoveReceived = false
                    pvList.clear(); pvUsiList.clear()
                    val posCmd = buildPositionCommand(getRootNode(node), node)
                        ?: boardToSfen(node.board, node.currentPlayer, node.senteHand, node.goteHand)
                            .takeIf { it.isNotEmpty() }?.let { "position sfen $it" }
                    if (posCmd != null) {
                        engine.sendCommand(posCmd)
                        sendGo("go movetime $analysisTimeMs")
                    }
                }

                // 棋譜テキスト (CSA / USI / KIF) を読み込んで新しい棋譜にする。
                // クリップボードからの読み込みと、他アプリからの共有 (ACTION_SEND) で共通に使う
                val loadKifuText: (String) -> Unit = { text ->
                    val freshRoot = KifuNode(createInitialBoard(), emptyMap(), emptyMap(), Player.SENTE)
                    // 読み込み中の1手ごとには保存しない（今表示している棋譜の履歴を上書きしてしまうため）。読み終えてから保存する
                    val noSave: (KifuNode) -> Unit = {}
                    val newNode = when {
                        text.lines().any { Regex("^[+-]\\d{4}[A-Z]{2}").containsMatchIn(it.trim()) } ->
                            parseCsa(text, freshRoot, noSave)
                        text.contains("moves") || containsUsiSfen(text) || text.lines().any { Regex("^[1-9][a-i][1-9][a-i][+]?$").matches(it.trim()) } ->
                            parseKifu(text, freshRoot, noSave)
                        else ->
                            parseKif(text, freshRoot, noSave)
                    }
                    val names = extractPlayerNames(text)
                    names.sente?.let { senteName = it; prefs.edit().putString("sente_name", it).apply() }
                    names.gote?.let { goteName = it; prefs.edit().putString("gote_name", it).apply() }
                    gameResult = extractGameResult(text) ?: ""
                    prefs.edit().putString("game_result", gameResult).apply()
                    pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap(); pvBranchPath = null
                    humanPlayer = null
                    if (newNode != null) {
                        // 読み込んだ棋譜は新しい履歴として保存する
                        historyId = null
                        gameDate = extractGameDate(text)
                        prefs.edit().remove("history_id").putString("game_date", gameDate).apply()
                        currentNode = freshRoot; saveKifu(freshRoot)
                    }
                }

                // 盤を最大化しているか (どのレイアウトでも、盤・対局者・前後の手のボタン・メニューだけを置く)
                var maximized by rememberSaveable { mutableStateOf(false) }
                // 局面編集を始める。解析・対局を止め、今の局面から編集する
                // 画像から局面を読み込む: 読み込んだ画像・盤の四隅・読み取り中か
                var importBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
                var importCorners by remember { mutableStateOf<List<android.graphics.PointF>>(emptyList()) }
                // 最後に読み取った画像と、そのときの「後手から見た盤」「詰将棋」。局面編集から枠の合わせ直しに戻るときに使う
                var lastImportBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
                // 局面編集中に重ねて見せる、読み取った画像の盤のまわり (画面の盤と同じ向き) と、出しているか
                var sourceImage by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
                var showSourceImage by remember { mutableStateOf(true) }
                // カメラで盤を写す画面 (映像の中の盤の枠をその場で見せる)
                var showCamera by remember { mutableStateOf(false) }
                // 読み取る画像をカメラで撮ったか。そのときは枠を合わせる画面のキャンセルでカメラへ戻る
                var importFromCamera by remember { mutableStateOf(false) }
                // カメラの拡大率 (撮影画面に戻ったときに引き継ぐ)
                var cameraZoom by remember { mutableFloatStateOf(1f) }
                var importFromGote by remember { mutableStateOf(false) }
                var importBusy by remember { mutableStateOf(false) }
                val boardCnn = remember { lazy { BoardCnn(assets.open("board_cnn.weights")) } }
                val openBoardImage: (Uri) -> Unit = { uri ->
                    coroutineScope.launch {
                        val loaded = withContext(Dispatchers.Default) {
                            runCatching {
                                // 大きな写真は長い辺 2000px までに縮めて読む (読み取りにはそれで十分)
                                val src = android.graphics.ImageDecoder.createSource(contentResolver, uri)
                                val bmp = android.graphics.ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                                    val big = maxOf(info.size.width, info.size.height)
                                    if (big > 2000) decoder.setTargetSampleSize((big + 1999) / 2000)
                                }
                                bmp to BoardLocator.locate(bmp)
                            }.getOrNull()
                        }
                        if (loaded == null) {
                            Toast.makeText(this@MainActivity, R.string.import_failed, Toast.LENGTH_SHORT).show()
                        } else {
                            importCorners = loaded.second
                            importFromGote = false
                            importFromCamera = false
                            importBitmap = loaded.first
                        }
                    }
                }
                val pickImageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
                    if (uri != null) openBoardImage(uri)
                }
                // カメラで撮った写真は、アプリのキャッシュの決まったファイルに書いてもらう
                LaunchedEffect(sharedImageUri.value) {
                    val uri = sharedImageUri.value ?: return@LaunchedEffect
                    sharedImageUri.value = null
                    openBoardImage(uri)
                }

                val startEditing = {
                    engine.sendCommand("stop")
                    isAnalysisMode = false; isAutoAnalysis = false; humanPlayer = null
                    pvList.clear(); pvUsiList.clear(); engineOutput = ""
                    pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap(); pvBranchPath = null
                    selectedSquare = null; selectedHandPiece = null
                    maximized = false
                    editState = PositionEditState(currentNode)
                }
                // 画像から読み取った盤で局面編集を始める。間違いを直してから完了すると、新しい棋譜になる
                val startEditingRecognized: (RecognizedBoard) -> Unit = { rec ->
                    startEditing()
                    editState = PositionEditState(currentNode, rec)
                }
                // 局面編集を終える。局面を変えていたら、その局面から始まる新しい棋譜にする
                val finishEditing = {
                    val st = editState
                    editState = null
                    val base = st?.start
                    if (st != null && !st.fromImage && st.isChanged && base != null && getRootNode(base).children.isNotEmpty()) {
                        // 指し手のある棋譜から編集したときは、編集を始めた局面から分かれる分岐として棋譜に加える。
                        // 同じ局面に編集した分岐がもうあれば、それを使う
                        val sfen = st.sfen()
                        val node = base.children.firstOrNull {
                            it.moveLabel == EDITED_POSITION_LABEL && boardToSfen(it.board, it.currentPlayer, it.senteHand, it.goteHand) == sfen
                        } ?: st.toBranchNode().also { base.children.add(it) }
                        if (pvBranchPath != null) { pvBranchPath = null; pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap() }
                        currentNode = node
                        resetKey++
                        saveKifu(node)
                    } else if (st != null && (st.isChanged || st.fromImage)) {
                        // 画像から読み込んだ局面なら、写真と直した局面を学習用の見本に残す (デバッグ版だけ)
                        val sampleBitmap = lastImportBitmap
                        if (st.fromImage && sampleBitmap != null && TrainingSamples.enabled(this@MainActivity)) {
                            val corners = importCorners; val fromGote = importFromGote
                            val recognized = st.recognizedSfen; val corrected = st.sfen(); val tsume = st.tsume
                            coroutineScope.launch(Dispatchers.IO) {
                                TrainingSamples.save(this@MainActivity, sampleBitmap, corners, fromGote, tsume, recognized, corrected)
                            }
                        }
                        val root = st.toRootNode()
                        senteName = st.senteName ?: senteColorName; goteName = st.goteName ?: goteColorName; gameResult = ""
                        historyId = null; gameDate = null
                        analysisHistory.clear(); analysisUsiHistory.clear()
                        // 編集した局面は、まだ1手も指していなくても新しい棋譜として「過去の棋譜」に保存する
                        val newId = KifuHistoryManager.newId()
                        historyId = newId
                        prefs.edit()
                            .remove("sente_name").remove("gote_name").remove("game_result")
                            .remove("game_date").putString("history_id", newId)
                            .apply()
                        // 画像から読み取った名前は残す
                        st.senteName?.let { prefs.edit().putString("sente_name", it).apply() }
                        st.goteName?.let { prefs.edit().putString("gote_name", it).apply() }
                        currentNode = root
                        resetKey++
                        saveKifu(root)
                    }
                }

                // 他アプリの共有ボタンから受け取った棋譜テキストを読み込む
                LaunchedEffect(sharedKifuText.value) {
                    val text = sharedKifuText.value ?: return@LaunchedEffect
                    sharedKifuText.value = null
                    loadKifuText(text)
                }

                // バックグラウンドから復帰時にエンジンが準備中のまま止まっていたら再起動する
                // (1回の再作成で readyok が来るとは限らないため、タイムアウト付きで複数回試す)
                LaunchedEffect(resumeCount.intValue) {
                    Log.d("EngineDebug", "resume check: count=${resumeCount.intValue} isEngineReady=$isEngineReady engine=$engine")
                    if (resumeCount.intValue <= 1 || isEngineReady) return@LaunchedEffect

                    val maxAttempts = 3
                    val readyTimeoutMs = 8000L
                    var attempt = 0
                    while (!isEngineReady && attempt < maxAttempts) {
                        attempt++
                        Log.d("EngineDebug", "restarting engine (attempt $attempt/$maxAttempts): old=$engine")
                        val old = engine
                        withContext(Dispatchers.IO) { old.stop() }
                        engine = createEngine(this@MainActivity, selectedEngine)
                        Log.d("EngineDebug", "restarted engine: new=$engine")

                        var waited = 0L
                        while (!isEngineReady && waited < readyTimeoutMs) {
                            delay(200)
                            waited += 200
                        }
                        Log.d("EngineDebug", "attempt $attempt result: isEngineReady=$isEngineReady after ${waited}ms")
                    }
                    if (!isEngineReady) {
                        Log.e("EngineDebug", "engine restart failed after $maxAttempts attempts")
                    }
                }

                // 解析中は盤面に矢印を表示する。解析停止で空になり、矢印は薄くして残す。
                // - 候補手: 現局面の解析結果（候補カード）の数だけ、カードと同じ色で塗りつぶした矢印。
                //   評価値の低い順に描き、最善手（カードの1番目）を一番上にする。
                //   移動先のマスにはカードの並び順（1, 2, 3, ...）を表示する
                // - 本譜の次の手: 本譜上で解析しているとき、塗りつぶしなしの矢印を一番上に描く
                val pvFillColors = listOf(getPvColor(1), getPvColor(2), getPvColor(3), getPvColor(4))
                val pvEdgeColors = listOf(getPvAccentColor(1), getPvAccentColor(2), getPvAccentColor(3), getPvAccentColor(4))
                val nextMoveEdgeColor = MaterialTheme.colorScheme.onSurface
                val moveArrows: List<MoveArrow> = if (!(isAnalysisMode || isAutoAnalysis)) emptyList() else buildList {
                    val actualNext = actualNextNode(currentNode)
                    // カードと同じ並べ方 (sortedByDescending) で順位を決め、描画だけ逆順にする。
                    // sortedBy で昇順に並べてから順位を逆算すると、同点の候補同士で順位が入れ替わってしまう
                    val cardOrder = pvList.entries.sortedByDescending { (_, pvText) -> extractScore(this@MainActivity, pvText, currentPlayer) }
                    cardOrder.withIndex().reversed().forEach { (idx, entry) ->
                        val rank = entry.key
                        val usi = pvUsiList[rank]?.firstOrNull() ?: return@forEach
                        val i = (rank - 1).coerceIn(0, 3)
                        val order = idx + 1 // カードの並び（評価値の高い順）での順位
                        val ringColor = if (actualNext != null && isSameMove(usi, currentNode, actualNext)) actualMoveRingColor(currentPlayer) else null
                        moveArrowFromUsi(usi, pvFillColors[i], pvEdgeColors[i], order.toString(), ringColor)?.let { add(it) }
                    }
                    actualNext?.takeIf { showNextMoveArrow }?.let { next ->
                        val to = next.lastTo ?: return@let
                        val dropType = if (next.lastFrom == null) next.board[to]?.type else null
                        add(MoveArrow(next.lastFrom, to, dropType, fillColor = null, edgeColor = nextMoveEdgeColor))
                    }
                }

                // 駒打ちの矢印は「持ち駒 → 盤面」を横断して引く必要があるため、
                // 両コンポーネントの画面上の位置を LayoutCoordinates で保持しておく
                var boardBoxCoords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
                val handPieceCoords = remember { mutableStateMapOf<Pair<Player, PieceType>, androidx.compose.ui.layout.LayoutCoordinates>() }
                val onBoardBoxPositioned: (androidx.compose.ui.layout.LayoutCoordinates) -> Unit = { boardBoxCoords = it }
                // 局面編集で持ち駒・ゴミ箱から盤へ駒を飛ばすための、最後に見えていた画面上の範囲
                val handPieceRects = remember { mutableStateMapOf<Pair<Player, PieceType>, androidx.compose.ui.geometry.Rect>() }
                var trashRect by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
                val onHandPiecePositioned: (Player, PieceType, androidx.compose.ui.layout.LayoutCoordinates) -> Unit =
                    { p, t, c -> handPieceCoords[Pair(p, t)] = c; if (c.isAttached) handPieceRects[Pair(p, t)] = c.boundsInWindow() }
                val editMotionProgress = rememberMotionProgress(boardMotion)
                // 盤・持ち駒を含むエリアのスクロール位置。DropMoveArrowOverlay はこのエリアの
                // 外側（画面全体オーバーレイ）にあるため、描画フェーズでスクロール量を読ませて
                // スクロールのたびに矢印の位置を再計算させる。
                val boardAreaScrollState = rememberScrollState()

                // 準備完了ポップアップを bottomBar のすぐ上に出すため、bottomBar の高さを測る
                var bottomBarHeightPx by remember { mutableIntStateOf(0) }
                val density = LocalDensity.current

                // 読み筋カードが示す局面。カードをタップして読み筋を進めると手番が変わるが、
                // カードの並びと番号は解析した局面（分岐の起点）の手番で決めたまま変えない
                val cardNode = if (pinnedPvList.isNotEmpty()) pvBranchPath?.firstOrNull()?.parent ?: currentNode else currentNode
                val cardUsiList: Map<Int, List<String>> = pinnedPvUsiList.ifEmpty { pvUsiList }
                val pvCards: @Composable () -> Unit = pvCards@{
                    if (editing != null) return@pvCards
                    val actualNext = actualNextNode(cardNode)
                    pinnedPvList.ifEmpty { pvList.toMap() }.entries
                        .sortedByDescending { (_, pvText) -> extractScore(this@MainActivity, pvText, cardNode.currentPlayer) }
                        .forEachIndexed { index, (rank, pvText) ->
                            val isActual = actualNext != null &&
                                cardUsiList[rank]?.firstOrNull()?.let { isSameMove(it, cardNode, actualNext) } == true
                            PvInfoCard(
                                rank, index + 1, pvText, if (rank == selectedPvRank) currentNode.moveLabel else "",
                                ringColor = if (isActual) actualMoveRingColor(cardNode.currentPlayer) else null
                            ) {
                                selectedPvRank = rank
                                playPvBranch(rank, pvList.toMap(), pvUsiList.toMap(), pinnedPvList, pinnedPvUsiList, pvBranchPath, currentNode, engine) { pinned, pinnedUsi, lastNode, branchNodes, analysisMode ->
                                    pinnedPvList = pinned; pinnedPvUsiList = pinnedUsi
                                    pvBranchPath = branchNodes
                                    currentNode = lastNode; isAnalysisMode = analysisMode
                                }
                            }
                        }
                }

                val topP = if (isBoardFlipped) Player.SENTE else Player.GOTE
                val botP = if (isBoardFlipped) Player.GOTE else Player.SENTE
                val isHumanTurn = humanPlayer == null || currentPlayer == humanPlayer
                // 持ち駒を盤の駒と同じ大きさにするための、盤の1マスの幅 (どのレイアウトでも盤と同じ)
                var handCellWidth by remember { mutableStateOf(Dp.Unspecified) }
                // 上下の対局者の名前の行の高さ (px)
                val nameHeights = remember { mutableStateMapOf<Player, Int>() }
                val playerSection: @Composable (Player, Boolean) -> Unit = { p, handOnTop ->
                    val isSente = p == Player.SENTE
                    // 画像から読み取った局面を編集している間は、読み取った名前を見せる
                    val shownName = if (editing?.fromImage == true) (if (isSente) editing.senteName ?: senteColorName else editing.goteName ?: goteColorName)
                        else if (isSente) senteName else goteName
                    PlayerStatusSection(shownName, if (isSente) "▲" else "△", currentPlayer == p, if (isSente) senteHand else goteHand, if (editing != null) editing.selectedHand else selectedHandPiece, currentPlayer, isBoardFlipped, handOnTop = handOnTop, gameResult = if (editing != null) "" else gameResult, remainingMs = if (editing != null) null else if (isSente) currentNode.senteRemainingMs else currentNode.goteRemainingMs, onNameClick = { editingPlayerMark = if (isSente) "▲" else "△" }, onPiecePositioned = onHandPiecePositioned, handCellWidth = handCellWidth, onNameHeight = { nameHeights[p] = it },
                        onEditTap = editing?.let { e -> { pl, t -> e.onHandTap(pl, t) } }) { if (isHumanTurn) { selectedHandPiece = it; selectedSquare = null } }
                }
                val board: @Composable (Modifier) -> Unit = { boardModifier ->
                    ShogiBoard(boardState, if (editing != null) editing.selectedSquare else selectedSquare, { r, c ->
                        if (editing != null) editing.onSquareTap(Pair(r, c))
                        else if (isHumanTurn) handleSquareClick(r, c, boardState, currentPlayer, selectedSquare, selectedHandPiece, currentNode, saveKifu) { s, h, n, p ->
                            selectedSquare = s; selectedHandPiece = h
                            if (n != null) currentNode = n
                            if (p != null) promotionPendingBy = p
                        }
                    }, isBoardFlipped, boardModifier,
                        if (editing != null) null else currentNode.lastFrom, if (editing != null) null else currentNode.lastTo,
                        if (editing != null) 0 else currentNode.pvColorIndex, if (editing != null) emptyList() else moveArrows, onBoardBoxPositioned,
                        markedSquares = editing?.uncertain?.toSet() ?: emptySet(),
                        ghostPieces = editing?.guesses?.toMap() ?: emptyMap(),
                        motion = boardMotion, motionProgress = editMotionProgress)
                }

                // レイアウトは3種類:
                //  portrait  … 縦長。上から対局者・盤・対局者・読み筋カード、形勢グラフとボタンは下部バー (スマホ、タブレットの縦向き)
                //  square    … ほぼ正方形。盤の右の列に対局者と読み筋カード、形勢グラフとボタンは下部バー (Fold を開いたとき)
                //  landscape … 横長。左に盤だけを画面の高さいっぱいに置き、右の列に対局者・読み筋カード・形勢グラフ・ボタン (タブレットの横向き)
                // 自動では、幅 840dp 以上で横に並べる列を使い、そのうち幅が高さの 1.4 倍以上なら landscape にする
                // (正方形に近い画面で landscape にすると右の列が狭くなりすぎる)
                val effectiveLayout = run {
                    val conf = androidx.compose.ui.platform.LocalConfiguration.current
                    when {
                        layoutMode != LAYOUT_AUTO -> layoutMode
                        conf.screenWidthDp < 840 -> LAYOUT_PORTRAIT
                        conf.screenWidthDp >= conf.screenHeightDp * 1.4f -> LAYOUT_LANDSCAPE
                        else -> LAYOUT_SQUARE
                    }
                }
                val isWide = effectiveLayout != LAYOUT_PORTRAIT
                val showMaximized = maximized
                androidx.activity.compose.BackHandler(enabled = showMaximized) { maximized = false }
                // 名前の行の高さ。測った値を使うが、まだ測っていないときや縮んだ値に引きずられないよう、
                // 名前の字 (20sp) と上下の余白 (4dp ずつ) の高さを下限にする
                val nameMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
                val nameLineHeight = remember(nameMeasurer) { nameMeasurer.measure("▲", androidx.compose.ui.text.TextStyle(fontSize = 20.sp)).size.height }
                val nameHeight = with(density) { maxOf((nameHeights.values.maxOrNull() ?: 0).toDp(), nameLineHeight.toDp() + 8.dp) }
                // 最大化して盤が大きくなるときだけ最大化できるようにする。通常の表示で描いた盤の幅と、
                // 最大化したときの盤の幅 (画面からシステムバーと余白 8dp ずつを除いた広さで計算) を比べる
                var normalBoardWidth by remember { mutableStateOf(0.dp) }
                val windowSize = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
                val insets = WindowInsets.safeDrawing
                val maxBoardWidth = with(density) {
                    val w = (windowSize.width - insets.getLeft(this, androidx.compose.ui.unit.LayoutDirection.Ltr) - insets.getRight(this, androidx.compose.ui.unit.LayoutDirection.Ltr)).toDp() - 16.dp
                    val h = (windowSize.height - insets.getTop(this) - insets.getBottom(this)).toDp() - 16.dp
                    computeMaxLayout(w, h, nameHeight, boardExtraHeight()).cell * 9 + boardExtraWidth
                }
                // 局面編集中は最大化しない（手番などを切り替える欄を出せないため）
                val canMaximize = editing == null && maxBoardWidth > normalBoardWidth * 1.05f
                // 画面の大きさが変わったら (回転・Fold の開閉) 最大化をやめる。最大化の意味があるかどうかも変わるため
                var lastWindowSize by remember { mutableStateOf(windowSize) }
                if (windowSize != lastWindowSize) { lastWindowSize = windowSize; maximized = false }
                // landscape では形勢グラフとボタンを下部バーではなく右の列の下に置き、盤を画面の高さいっぱいに大きくする
                val sidePanel = effectiveLayout == LAYOUT_LANDSCAPE && !showMaximized
                if (sidePanel || showMaximized) SideEffect { bottomBarHeightPx = 0 }

                // 形勢グラフ (樹形図) とボタンの行。下部バーか、横長の画面では右の列の下に置く
                val controls: @Composable (Boolean) -> Unit = { grid ->
                            if (editing != null) PositionEditPanel(
                                editing,
                                // 画像から読み取った局面なら、写真の枠を合わせ直す画面へ戻れる (今の編集は捨てる)
                                onBackToImage = lastImportBitmap?.takeIf { editing.fromImage }?.let { bmp -> {
                                    editState = null
                                    importBitmap = bmp
                                } },
                                sourceImageShown = showSourceImage.takeIf { editing.fromImage && sourceImage != null },
                                onToggleSourceImage = { showSourceImage = !showSourceImage }
                            ) { finishEditing() } else
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                KifuTreeSection(currentNode, currentPath) { node ->
                                    // 樹形図のタップで表示中のPV手順の外へ移動したら、PV表示を解除する
                                    if (pvBranchPath != null && node !in currentPath) {
                                        pvBranchPath = null; pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap()
                                    }
                                    currentNode = node
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                val clipboard = LocalClipboardManager.current
                                val inGame = humanPlayer != null
                                // ボタンを1列か、狭い列では2行2列に並べる
                                val buttons = mutableListOf<@Composable RowScope.() -> Unit>()
                                buttons.add {
                                    BarButton(
                                        icon = { Icon(Icons.Default.ContentPaste, stringResource(R.string.action_load_from_clipboard_desc)) },
                                        label = stringResource(R.string.action_load_from_clipboard_label),
                                        onClick = { clipboard.getText()?.text?.let(loadKifuText) }
                                    )
                                }
                                buttons.add {
                                    val analyzeActive = inGame || (isAnalysisMode && !isAutoAnalysis)
                                    BarButton(
                                        icon = { Icon(painterResource(if (analyzeActive) R.drawable.stop_circle_24px else R.drawable.network_intelligence_24px), stringResource(R.string.action_analyze)) },
                                        label = when {
                                            inGame -> stringResource(R.string.action_stop_game)
                                            isAnalysisMode || isAutoAnalysis -> stringResource(R.string.action_stop)
                                            !isEngineReady -> stringResource(R.string.action_preparing)
                                            else -> stringResource(R.string.action_analyze)
                                        },
                                        // 停止はエンジンの準備中でもできるようにする（対局中にエンジンを切り替えた場合など）
                                        enabled = isEngineReady || inGame || isAnalysisMode || isAutoAnalysis,
                                        highlighted = analyzeActive,
                                        onClick = {
                                            if (inGame) {
                                                humanPlayer = null; engine.sendCommand("stop")
                                            } else if (isAnalysisMode || isAutoAnalysis) {
                                                isAnalysisMode = false; isAutoAnalysis = false; engine.sendCommand("stop")
                                            } else {
                                                pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap(); isAnalysisMode = true
                                            }
                                        }
                                    )
                                }
                                // 対局中は解析・本譜を使わないので、対局の中止だけを置く
                                if (!inGame) {
                                    buttons.add {
                                        BarButton(
                                            icon = {
                                                if (isAutoAnalysis) Icon(painterResource(R.drawable.stop_circle_24px), stringResource(R.string.action_stop))
                                                else Icon(Icons.Outlined.FastForward, stringResource(R.string.action_analyze_all))
                                            },
                                            label = stringResource(if (isAutoAnalysis) R.string.action_stop else R.string.action_analyze_all),
                                            enabled = isAutoAnalysis || isEngineReady,
                                            highlighted = isAutoAnalysis,
                                            onClick = {
                                                if (isAutoAnalysis) {
                                                    isAnalysisMode = false; isAutoAnalysis = false; engine.sendCommand("stop")
                                                } else {
                                                    pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap(); isAutoAnalysis = true
                                                }
                                            }
                                        )
                                    }
                                    buttons.add {
                                        BarButton(
                                            icon = { Icon(painterResource(R.drawable.undo_24px), stringResource(R.string.action_main_line)) },
                                            label = stringResource(R.string.action_main_line),
                                            enabled = !isOnMainLine,
                                            onClick = {
                                                // 枝分かれの元を辿って本譜（最初の非PV子の列）上の分岐点へ戻る。
                                                // 枝分かれの手順や形勢は削除せず残す
                                                val ancestors = mutableListOf<KifuNode>()
                                                var p: KifuNode? = currentNode
                                                while (p != null) { ancestors.add(0, p); p = p.parent }
                                                var mainNode = ancestors[0]
                                                for (next in ancestors.drop(1)) {
                                                    if (mainNode.children.firstOrNull { !it.isPvBranch } !== next) break
                                                    mainNode = next
                                                }
                                                currentNode = mainNode
                                                pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap(); pvBranchPath = null
                                            }
                                        )
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    buttons.chunked(if (grid) 2 else buttons.size).forEach { line ->
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            line.forEach { it() }
                                        }
                                    }
                                }
                            }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                Scaffold(
                    modifier = Modifier.fillMaxSize()
                        // 局面編集中に、盤・駒台・ボタンのない所をタップすると、選んでいる駒の選択をやめる
                        .then(if (editing != null) Modifier.clickable(interactionSource = null, indication = null) {
                            editing.selection = null; editing.popupSquare = null
                        } else Modifier),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    bottomBar = {
                        if (!showMaximized && !sidePanel) Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { bottomBarHeightPx = it.height }
                        ) {
                            Box(modifier = Modifier.navigationBarsPadding()) { controls(false) }
                        }
                    }
                ) { innerPadding ->
                    if (showMaximized) {
                        // 最大化: 盤・両対局者 (名前と持ち駒)・前後の手と元に戻すボタン・メニューだけを置く。
                        // 上下に積む並べ方 (縦長の画面向き) と、盤の右に対局者とボタンを置く並べ方 (横長の画面向き) の
                        // 両方で盤のマスの大きさを計算し、盤が大きくなる方を使う
                        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(8.dp)) {
                            val gap = 8.dp
                            val maxLayout = computeMaxLayout(maxWidth, maxHeight, nameHeight, boardExtraHeight())
                            val useSide = maxLayout.side
                            val cell = maxLayout.cell
                            SideEffect { handCellWidth = cell }
                            val boardWidth = cell * 9 + boardExtraWidth
                            val index = currentPath.indexOf(currentNode).coerceAtLeast(0)
                            val canBack = index > 0
                            val canForward = index < currentPath.size - 1
                            val goBack = { currentPath.indexOf(currentNode).takeIf { it > 0 }?.let { currentNode = currentPath[it - 1] }; Unit }
                            val goForward = { currentPath.indexOf(currentNode).takeIf { it in 0 until currentPath.size - 1 }?.let { currentNode = currentPath[it + 1] }; Unit }
                            val counter: @Composable () -> Unit = {
                                Text(
                                    stringResource(R.string.move_counter, currentNode.moveCount, (currentPath.size - 1).coerceAtLeast(0)),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1
                                )
                            }
                            val back: @Composable (Modifier) -> Unit = { m -> MaxNavButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.nav_previous), canBack, m, goBack) }
                            val forward: @Composable (Modifier) -> Unit = { m -> MaxNavButton(Icons.AutoMirrored.Filled.ArrowForward, stringResource(R.string.nav_next), canForward, m, goForward) }
                            // 元に戻すボタン。最大化ボタンと同じ形で、最大化ボタンがあった右上 (上側の対局者の右) に置く
                            val restore: @Composable () -> Unit = {
                                IconButton(onClick = { maximized = false }) {
                                    Icon(Icons.Filled.FullscreenExit, stringResource(R.string.restore_board))
                                }
                            }
                            if (useSide) {
                                // 盤の左の列にメニュー・前後の手・反転を縦に並べ、右の列は対局者だけにして盤を広く取る
                                Row(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalArrangement = Arrangement.spacedBy(gap),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.width(MAX_SIDE_BUTTON).fillMaxHeight(),
                                        verticalArrangement = Arrangement.SpaceBetween,
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        MenuButton { showMenu = true }
                                        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                                            back(Modifier.size(MAX_SIDE_BUTTON))
                                            forward(Modifier.size(MAX_SIDE_BUTTON))
                                        }
                                        FlipButton { isBoardFlipped = !isBoardFlipped }
                                    }
                                    board(Modifier.width(boardWidth))
                                    Column(
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                        verticalArrangement = Arrangement.SpaceBetween,
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Row(verticalAlignment = Alignment.Top) {
                                            Box(modifier = Modifier.weight(1f)) { playerSection(topP, false) }
                                            restore()
                                        }
                                        counter()
                                        playerSection(botP, true)
                                    }
                                }
                            } else {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically)
                                ) {
                                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(gap)) {
                                        MenuButton { showMenu = true }
                                        Box(modifier = Modifier.weight(1f)) { playerSection(topP, false) }
                                        restore()
                                    }
                                    board(Modifier.width(boardWidth))
                                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(gap)) {
                                        FlipButton { isBoardFlipped = !isBoardFlipped }
                                        Box(modifier = Modifier.weight(1f)) { playerSection(botP, true) }
                                    }
                                    // 親指で押しやすいよう、前後の手を一番下の行に大きく置く
                                    Row(
                                        modifier = Modifier.fillMaxWidth().height(56.dp),
                                        horizontalArrangement = Arrangement.spacedBy(gap),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        back(Modifier.weight(1f))
                                        Box(modifier = Modifier.weight(1.2f), contentAlignment = Alignment.Center) { counter() }
                                        forward(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else if (isWide) {
                        // 盤をなるべく大きくするため、左からメニューボタン・盤・(対局者・読み筋カード・対局者) の3列にする
                        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(8.dp)) {
                            val gap = 8.dp
                            val menuWidth = 48.dp
                            // 右の列の幅は持ち駒が全種類並ぶだけ (形勢グラフとボタンも置くときはそれらが使える幅) 取り、残りを盤にする
                            val minSideWidth = if (sidePanel) 400.dp else 260.dp
                            // 盤の高さには筋の数字の行も含めて、画面の高さに収める (文字を大きくする設定だと数字の行が高くなる)
                            val extraHeight = boardExtraHeight()
                            val boardWidth = minOf(maxWidth - menuWidth - minSideWidth - gap * 2, boardWidthForHeight(maxHeight, extraHeight)).coerceAtLeast(0.dp)
                            // 持ち駒は盤の駒と同じ大きさ。右の列に収まらないときは折り返す
                            SideEffect { handCellWidth = (boardWidth - boardExtraWidth) / 9; normalBoardWidth = boardWidth }
                            // スマホの横向きのように右の列の高さが足りないか
                            val lowSidePanel = sidePanel && maxHeight < 560.dp
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                Column(modifier = Modifier.height(boardHeightForWidth(boardWidth, extraHeight)), verticalArrangement = Arrangement.SpaceBetween) {
                                    MenuButton(Modifier.padding(top = 4.dp)) { showMenu = true }
                                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                        if (editing != null) TrashButton(editing, Modifier.onGloballyPositioned { trashRect = it.boundsInWindow() })
                                        FlipButton { isBoardFlipped = !isBoardFlipped }
                                    }
                                }
                                board(Modifier.width(boardWidth))
                                // 対局者・読み筋カード・対局者の列
                                val playersColumn: @Composable (Modifier, Boolean) -> Unit = { m, withControls ->
                                    Column(modifier = m.fillMaxHeight()) {
                                        Row(verticalAlignment = Alignment.Top) {
                                            Box(modifier = Modifier.weight(1f)) { playerSection(topP, false) }
                                            // 右上の最大化ボタン (最大化して盤が大きくなるときだけ)
                                            if (canMaximize) IconButton(onClick = { maximized = true }) {
                                                Icon(Icons.Filled.Fullscreen, stringResource(R.string.maximize_board))
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                                            pvCards()
                                        }
                                        playerSection(botP, true)
                                        if (withControls) {
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Surface(
                                                color = MaterialTheme.colorScheme.surfaceContainer,
                                                shape = MaterialTheme.shapes.extraLarge
                                            ) { controls(false) }
                                        }
                                    }
                                }
                                // スマホの横向きのように高さが足りないときは、上段に両対局者 (名前と持ち駒) を左右に並べ、
                                // その下に読み筋カード、下段に形勢グラフとボタンを右側の幅いっぱいに置く。
                                // (対局者・読み筋・形勢グラフ・ボタンを縦1列に積むとボタンが押しつぶされ、
                                //  形勢グラフを対局者の横の列に置くと幅が狭すぎて読めない)
                                if (lowSidePanel) {
                                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(gap)) {
                                            Box(modifier = Modifier.weight(1f)) { playerSection(topP, false) }
                                            Box(modifier = Modifier.weight(1f)) { playerSection(botP, false) }
                                            // 右上の最大化ボタン (最大化して盤が大きくなるときだけ)
                                            if (canMaximize) IconButton(onClick = { maximized = true }) {
                                                Icon(Icons.Filled.Fullscreen, stringResource(R.string.maximize_board))
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                                            pvCards()
                                        }
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                            shape = MaterialTheme.shapes.extraLarge
                                        ) { controls(false) }
                                    }
                                } else {
                                    playersColumn(Modifier.weight(1f), sidePanel)
                                }
                            }
                        }
                    }
                    else {
                        var boardBounds by remember { mutableStateOf(Rect.Zero) }
                        var menuBounds by remember { mutableStateOf(Rect.Zero) }
                        val isTablet = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600
                        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(top = innerPadding.calculateTopPadding())) {
                            // 盤の幅のうちマス以外 (段の数字の列と枠の余白) と、盤の高さのうちマス以外 (上下の余白・筋の数字の行)
                            // (上下の余白 8dp ずつと、文字の大きさの設定で高さが変わる筋の数字の行を含む)
                            val boardExtraHeight = boardExtraHeight() + 16.dp
                            val fullBoardWidth = maxWidth - 12.dp
                            val boardWidth = run {
                                val names = with(density) { ((nameHeights[Player.SENTE] ?: 0) + (nameHeights[Player.GOTE] ?: 0)).toDp() }
                                if (!isTablet || nameHeights.size < 2) return@run fullBoardWidth
                                // タブレットの縦向きは幅に対して高さが足りず、幅いっぱいの盤だと下の持ち駒と反転ボタンが
                                // bottomBar に隠れて押せない。また持ち駒は盤の駒と同じ大きさにして押しやすくする。
                                // 盤 (9マス) と上下の持ち駒 (1マスずつ、上下の余白 8dp) と名前が bottomBar の上に収まるマスの大きさにする
                                val free = maxHeight - innerPadding.calculateBottomPadding() - names - boardExtraHeight - 16.dp - 12.dp
                                val cell = free * boardCellAspect / 11f
                                // 極端に低い画面では、小さくしすぎずスクロールで見てもらう
                                (cell * 9 + boardExtraWidth).coerceIn(fullBoardWidth * 0.6f, fullBoardWidth)
                            }
                            // 持ち駒は盤の駒と同じ大きさにする
                            val cell = (boardWidth - boardExtraWidth) / 9
                            SideEffect { handCellWidth = cell; normalBoardWidth = boardWidth }
                            Column(modifier = Modifier.fillMaxSize().verticalScroll(boardAreaScrollState), horizontalAlignment = Alignment.CenterHorizontally) {
                                playerSection(topP, false)
                                // 盤を少しでも大きくするため、画面の端との余白は狭くする
                                board(Modifier.padding(horizontal = 6.dp, vertical = 8.dp).width(boardWidth).onGloballyPositioned { boardBounds = it.boundsInWindow() })
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    playerSection(botP, true)
                                    Row(Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        FlipButton { isBoardFlipped = !isBoardFlipped }
                                        if (editing != null) TrashButton(editing, Modifier.onGloballyPositioned { trashRect = it.boundsInWindow() })
                                    }
                                }
                                Column(modifier = Modifier.padding(8.dp)) { pvCards() }
                                // bottomBar に隠れる分をスクロールで見られるようにする
                                Spacer(modifier = Modifier.height(innerPadding.calculateBottomPadding()))
                            }
                            // スクロールしても動かないよう、スクロールする列の外に重ねる。盤より上に描くので、重なった所のタップはボタンが受ける
                            MenuButton(
                                Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = 8.dp, top = 4.dp)
                                    .onGloballyPositioned { menuBounds = it.boundsInWindow() }
                                    .then(floatingHalo(boardBounds.overlaps(menuBounds)))
                            ) { showMenu = true }
                        }
                    }
                }

                DropMoveArrowOverlay(
                    arrows = moveArrows,
                    boardState = boardState,
                    handCoordinates = { type -> handPieceCoords[Pair(currentPlayer, type)] },
                    boardCoordinates = boardBoxCoords,
                    modifier = Modifier.fillMaxSize(),
                    scrollValue = { if (!showMaximized && !isWide) boardAreaScrollState.value else 0 }
                )

                // 局面編集: 読み取った画像を半透明の小窓で重ね、見比べながら直せるようにする
                val srcImg = sourceImage
                if (editing != null && editing.fromImage && srcImg != null && showSourceImage) {
                    // 盤を裏返して表示しているときは、画像も回して盤と同じ向きにする
                    val shown = remember(srcImg, isBoardFlipped) {
                        if (!isBoardFlipped) srcImg
                        else android.graphics.Bitmap.createBitmap(srcImg, 0, 0, srcImg.width, srcImg.height, android.graphics.Matrix().apply { postRotate(180f) }, true)
                    }
                    ImportImageOverlay(shown, onClose = { showSourceImage = false }, modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing))
                }
                // 局面編集: 駒の右隣りに出す成・不成・逆向きのポップアップ
                editing?.let { EditPiecePopup(it, boardBoxCoords) }
                EditFlyOverlay(
                    motion = boardMotion, progress = editMotionProgress, boardCoords = boardBoxCoords,
                    sourceRect = { src, piece ->
                        when (src) {
                            is MotionSource.Hand -> handPieceRects[Pair(src.player, piece.type)]
                            MotionSource.Trash -> trashRect
                        }
                    },
                    isFlipped = isBoardFlipped, modifier = Modifier.fillMaxSize()
                )

                // エンジン準備完了の通知 (約1秒)。クリック系の Modifier を付けないので
                // タッチイベントは下の画面にそのまま届く
                LaunchedEffect(engineReadyToast) {
                    if (engineReadyToast != null) {
                        delay(2500)
                        engineReadyToast = null
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = engineReadyToast != null,
                    enter = androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        // 下部バーがない横長レイアウトでは、ナビゲーションバーの上に出す
                        .then(if (sidePanel || showMaximized) Modifier.navigationBarsPadding() else Modifier)
                        .padding(bottom = with(density) { bottomBarHeightPx.toDp() } + 8.dp)
                ) {
                    var shownName by remember { mutableStateOf("") }
                    engineReadyToast?.let { shownName = it }
                    EngineReadyToast(shownName, engineReadyBanner)
                }
                // Gemini アプリのように、左から画面全体にせり出すメニュー。右上の × か左へのスワイプで閉じる
                androidx.compose.animation.AnimatedVisibility(
                    visible = showMenu,
                    enter = androidx.compose.animation.slideInHorizontally(
                        androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)
                    ) { -it },
                    exit = androidx.compose.animation.slideOutHorizontally(
                        androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMedium)
                    ) { -it },
                    modifier = Modifier.fillMaxSize()
                ) {
                    androidx.activity.compose.BackHandler { showMenu = false }
                    FullScreenMenu(onClose = { showMenu = false }) {
                    val clipboard = LocalClipboardManager.current
                    // 局面編集中も中身は同じにして、編集中に使えないものはグレーアウトする
                    val notEditing = editing == null
                    run {
                            MenuItem(Icons.Outlined.RestartAlt,
                                text = { Text(stringResource(R.string.menu_reset)) },
                                enabled = notEditing,
                                onClick = {
                                    engine.sendCommand("stop")
                                    isAnalysisMode = false; isAutoAnalysis = false; humanPlayer = null
                                    currentNode = initialNode
                                    initialNode.children.clear()
                                    initialNode.evalScore = null
                                    senteName = senteColorName; goteName = goteColorName; gameResult = ""
                                    // 指し手は1手ごとに履歴へ保存済みなので、そのことを知らせる
                                    if (historyId != null) {
                                        Toast.makeText(this@MainActivity, R.string.kifu_saved_toast, Toast.LENGTH_SHORT).show()
                                    }
                                    // 次に指した手からは新しい棋譜として履歴に保存する
                                    historyId = null; gameDate = null
                                    pvList.clear(); pvUsiList.clear()
                                    pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap()
                                    pvBranchPath = null
                                    analysisHistory.clear(); analysisUsiHistory.clear()
                                    selectedSquare = null; selectedHandPiece = null
                                    resetKey++
                                    deletions.clear()
                                    prefs.edit()
                                        .remove("current_tree")
                                        .remove("sente_name")
                                        .remove("gote_name")
                                        .remove("game_result")
                                        .remove("game_date")
                                        .remove("history_id")
                                        .apply()
                                    showMenu = false
                                })
                            // 局面編集の開始 / 終了
                            MenuItem(if (notEditing) Icons.Outlined.Edit else Icons.Outlined.EditOff,
                                text = { Text(stringResource(if (notEditing) R.string.menu_edit_position else R.string.menu_edit_position_end)) },
                                onClick = { if (notEditing) startEditing() else finishEditing(); showMenu = false })
                            // 盤のスクショや写真から局面を読み取る
                            MenuItem(Icons.Outlined.Image,
                                text = { Text(stringResource(R.string.menu_import_image)) },
                                enabled = notEditing,
                                onClick = {
                                    pickImageLauncher.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    showMenu = false
                                })
                            MenuItem(Icons.Outlined.PhotoCamera,
                                text = { Text(stringResource(R.string.menu_import_camera)) },
                                enabled = notEditing,
                                onClick = { showCamera = true; showMenu = false })
                            MenuItem(Icons.AutoMirrored.Outlined.Backspace,
                                text = { Text(stringResource(R.string.menu_delete_last_move)) },
                                // 本譜・分岐の最後の手（次の手がない局面）を表示しているときだけ使える
                                enabled = notEditing && currentNode.parent != null && currentNode.children.isEmpty(),
                                onClick = {
                                    val node = currentNode
                                    val parent = node.parent
                                    val index = parent?.children?.indexOf(node) ?: -1
                                    if (parent != null && index >= 0) {
                                        deletions.add(Deletion(listOf(DeletedNode(parent, node, index)),
                                            analysisHistory[node]?.let { mapOf(node to it) } ?: emptyMap(),
                                            analysisUsiHistory[node]?.let { mapOf(node to it) } ?: emptyMap(),
                                            isLastMove = true))
                                        parent.children.removeAt(index)
                                        analysisHistory.remove(node); analysisUsiHistory.remove(node)
                                        pvBranchPath?.let { path ->
                                            val rest = path.filter { it !== node }
                                            if (rest.isEmpty()) { pvBranchPath = null; pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap() }
                                            else pvBranchPath = rest
                                        }
                                        currentNode = parent
                                        selectedSquare = null; selectedHandPiece = null
                                        resetKey++
                                        saveKifu(parent)
                                    }
                                    showMenu = false
                                })
                            MenuItem(Icons.Outlined.ContentCut,
                                text = { Text(stringResource(R.string.menu_delete_branches)) },
                                // 分岐（読み筋を含む）上の局面を表示しているときだけ使える
                                enabled = notEditing && !isOnMainLine,
                                onClick = {
                                    // 本譜（最初の非PV子の列）だけを残し、それ以外の子（分岐・読み筋）を削除する。
                                    // 本譜の各手の評価値はノードに残るので形勢グラフもそのまま
                                    val root = getRootNode(currentNode)
                                    val mainLine = HashSet<KifuNode>()
                                    val removed = mutableListOf<DeletedNode>()
                                    var n: KifuNode? = root
                                    while (n != null) {
                                        val cur: KifuNode = n
                                        mainLine.add(cur)
                                        val next = cur.children.firstOrNull { !it.isPvBranch }
                                        cur.children.forEachIndexed { i, c -> if (c !== next) removed.add(DeletedNode(cur, c, i)) }
                                        cur.children.removeAll { it !== next }
                                        n = next
                                    }
                                    // 元に戻せるよう、消した分岐と、その上の局面の解析結果を覚えておく
                                    if (removed.isNotEmpty()) {
                                        deletions.add(Deletion(removed,
                                            analysisHistory.filterKeys { it !in mainLine },
                                            analysisUsiHistory.filterKeys { it !in mainLine },
                                            isLastMove = false))
                                    }
                                    // 削除した分岐上にいたら、本譜上の分岐点へ戻る
                                    var p: KifuNode? = currentNode
                                    while (p != null && p !in mainLine) p = p.parent
                                    currentNode = p ?: root
                                    pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap(); pvBranchPath = null
                                    analysisHistory.keys.retainAll(mainLine); analysisUsiHistory.keys.retainAll(mainLine)
                                    selectedSquare = null; selectedHandPiece = null
                                    saveKifu(root)
                                    showMenu = false
                                })
                            MenuItem(Icons.AutoMirrored.Outlined.Undo,
                                text = { Text(stringResource(R.string.menu_undo_delete)) },
                                enabled = notEditing && deletions.isNotEmpty(),
                                onClick = {
                                    // 最終手の削除も分岐の削除も、新しいものから1回分ずつ元に戻す
                                    val d = deletions.removeAt(deletions.lastIndex)
                                    // 元の並び順に戻す（同じ親の中では小さい位置から順に差し込む）。
                                    // 削除のあとで同じ手を指し直していたら、そちらを残す
                                    var shown: KifuNode? = null
                                    for (r in d.nodes) {
                                        val same = r.parent.children.firstOrNull {
                                            it.moveLabel == r.node.moveLabel && it.isPvBranch == r.node.isPvBranch && it.pvColorIndex == r.node.pvColorIndex
                                        }
                                        if (same == null) r.parent.children.add(r.index.coerceAtMost(r.parent.children.size), r.node)
                                        if (shown == null) shown = same ?: r.node
                                    }
                                    d.pv.forEach { (k, v) -> if (k !in analysisHistory) analysisHistory[k] = v }
                                    d.usi.forEach { (k, v) -> if (k !in analysisUsiHistory) analysisUsiHistory[k] = v }
                                    // 最終手の削除を戻したときは、戻した手を表示する
                                    if (d.isLastMove && shown != null) {
                                        currentNode = shown
                                        if (pvBranchPath != null) { pvBranchPath = null; pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap() }
                                    }
                                    selectedSquare = null; selectedHandPiece = null
                                    resetKey++
                                    saveKifu(currentNode)
                                    showMenu = false
                                })
                            MenuItem(Icons.Outlined.FastForward,
                                text = { Text(stringResource(R.string.menu_analyze_to_end)) },
                                enabled = notEditing,
                                onClick = { isAutoAnalysis = true; pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap(); showMenu = false })
                            MenuItem(Icons.Outlined.ContentCopy,
                                text = { Text(stringResource(R.string.menu_export_main_line_csa)) },
                                enabled = notEditing,
                                onClick = {
                                    var root = currentNode
                                    while (root.parent != null) root = root.parent!!
                                    val csa = exportMainLineToCsa(root, senteName, goteName)
                                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(csa))
                                    Toast.makeText(this@MainActivity, R.string.exported_to_clipboard_toast, Toast.LENGTH_SHORT).show()
                                    showMenu = false
                                })
                            // 盤の左下の反転ボタンに気づかない人もいるので、メニューからも反転できるようにする
                            MenuItem({ Icon(painterResource(R.drawable.rotate_right_24px), contentDescription = null) },
                                text = { Text(stringResource(R.string.menu_flip_board)) },
                                onClick = { isBoardFlipped = !isBoardFlipped; showMenu = false })
                            MenuItem({ MarkIcon("▲") },
                                text = { Text(stringResource(R.string.menu_play_as_sente)) },
                                enabled = notEditing,
                                onClick = {
                                    isAnalysisMode = false; isAutoAnalysis = false
                                    engine.sendCommand("stop")
                                    humanPlayer = Player.SENTE
                                    showMenu = false
                                })
                            MenuItem({ MarkIcon("△") },
                                text = { Text(stringResource(R.string.menu_play_as_gote)) },
                                enabled = notEditing,
                                onClick = {
                                    isAnalysisMode = false; isAutoAnalysis = false
                                    engine.sendCommand("stop")
                                    humanPlayer = Player.GOTE
                                    showMenu = false
                                })
                            MenuItem(Icons.Outlined.History,
                                text = { Text(stringResource(R.string.menu_history)) },
                                enabled = notEditing,
                                onClick = { showHistoryDialog = true; showMenu = false })
                            MenuItem(Icons.Outlined.Upload,
                                text = { Text(stringResource(R.string.menu_export_all_history)) },
                                enabled = notEditing,
                                onClick = {
                                    val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.JAPAN).format(Date())
                                    exportKifuLauncher.launch("shogi_kifu_$ts.zip")
                                    showMenu = false
                                })
                            MenuItem(Icons.Outlined.Download,
                                text = { Text(stringResource(R.string.menu_import_history_zip)) },
                                enabled = notEditing,
                                onClick = {
                                    importKifuLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*"))
                                    showMenu = false
                                })
                            // 設定の上に、盤の最大化 / 元に戻す
                            MenuItem(if (maximized) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                text = { Text(stringResource(if (maximized) R.string.menu_restore_board else R.string.maximize_board)) },
                                // 最大化しても盤が大きくならない画面ではグレーアウトする
                                enabled = maximized || canMaximize,
                                onClick = { maximized = !maximized; showMenu = false })
                            MenuItem(Icons.Outlined.Settings,
                                text = { Text(stringResource(R.string.menu_settings)) },
                                onClick = { showSettingsDialog = true; showMenu = false })
                            // アプリに入れているソフトウェアのライセンスの一覧
                            MenuItem(Icons.Outlined.Info,
                                text = { Text(stringResource(R.string.menu_licenses)) },
                                onClick = { showLicenses = true; showMenu = false })
                            // 一番下: 駒のアニメーションのオン・オフ (押してもメニューは閉じない)
                            MenuItem(
                                icon = {
                                    Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                                        Checkbox(checked = animatePieces, onCheckedChange = null)
                                    }
                                },
                                text = { Text(stringResource(R.string.menu_animate_pieces)) },
                                onClick = {
                                    animatePieces = !animatePieces
                                    prefs.edit().putBoolean("animate_pieces", animatePieces).apply()
                                })
                    }
                    }
                }
                }

                if (showLicenses) LicensesScreen(onDismiss = { showLicenses = false })

                if (showCamera) {
                    androidx.activity.compose.BackHandler { showCamera = false }
                    CameraBoardScreen(
                        onCaptured = { bmp, corners ->
                            showCamera = false
                            // 撮った写真をアプリのキャッシュにも残す (読み取りがうまくいかなかったときに確かめられるように)
                            coroutineScope.launch(Dispatchers.IO) {
                                runCatching {
                                    val dir = java.io.File(cacheDir, "camera").apply { mkdirs() }
                                    java.io.FileOutputStream(java.io.File(dir, "board.jpg")).use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
                                }
                            }
                            importCorners = corners
                            importFromGote = false
                            importFromCamera = true
                            importBitmap = bmp
                        },
                        onCancel = { showCamera = false },
                        zoom = cameraZoom,
                        onZoomChanged = { cameraZoom = it }
                    )
                }

                importBitmap?.let { bmp ->
                    val cancelImport = {
                        importBitmap = null
                        if (importFromCamera) showCamera = true
                    }
                    androidx.activity.compose.BackHandler(enabled = !importBusy) { cancelImport() }
                    BoardImportScreen(
                        bitmap = bmp,
                        initialCorners = importCorners,
                        initialFromGote = importFromGote,
                        busy = importBusy,
                        onRecognize = { corners, fromGote ->
                            importBusy = true
                            lastImportBitmap = bmp
                            importCorners = corners; importFromGote = fromGote
                            coroutineScope.launch {
                                val rec = withContext(Dispatchers.Default) {
                                    val hands = BoardRecognizer.recognizeHands(boardCnn.value, bmp, corners)
                                    val names = PlayerNameReader.read(this@MainActivity, bmp, corners)
                                    BoardRecognizer.recognize(boardCnn.value, bmp, corners)
                                        .copy(senteHand = hands.first, goteHand = hands.second, senteName = names.first, goteName = names.second)
                                        .let { if (fromGote) it.rotated() else it }
                                        // 玉が 1 枚だけなら詰将棋とみなす (残りの駒は後手の持ち駒)。双玉なら実戦と同じ扱い
                                        .let { if (it.looksLikeTsume()) it.asTsume() else it }
                                }
                                sourceImage = withContext(Dispatchers.Default) { ImportImageCrop.crop(bmp, corners, fromGote) }
                                showSourceImage = true
                                importBusy = false
                                importBitmap = null
                                startEditingRecognized(rec)
                            }
                        },
                        onCancel = { cancelImport() }
                    )
                }

                if (showSettingsDialog) {
                    // ダイアログ内では下書きの値を動かし、保存を押したときだけ反映する（外側タップで閉じたら破棄）
                    var pendingEngine by remember { mutableStateOf(selectedEngine) }
                    var pendingTimeMs by remember { mutableLongStateOf(analysisTimeMs) }
                    var pendingMultiPv by remember { mutableIntStateOf(multiPvCount) }
                    var pendingThreads by remember { mutableIntStateOf(threadCount) }
                    var pendingLayout by remember { mutableStateOf(layoutMode) }
                    var pendingShowNextMoveArrow by remember { mutableStateOf(showNextMoveArrow) }
                    AlertDialog(onDismissRequest = { showSettingsDialog = false }, title = { Text(
                        text = buildAnnotatedString {
                            append(stringResource(R.string.settings_title_prefix))
                            withStyle(style = SpanStyle(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Normal
                            )) {
                                append("(")
                                append(engineLabel(this@MainActivity, selectedEngine, engineIdName))
                                append(")")
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium
                    ) },
                        text = {
                            // 項目が増えて低い画面では収まらないので、スクロールできるようにする
                            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                                // エンジン選択
                                Column {
                                    Text(stringResource(R.string.settings_engine_label), style = MaterialTheme.typography.labelMedium)
                                    ENGINE_CHOICES.forEach { (id, label) ->
                                        // 名前の部分をタップしても選べるよう、行全体を選択対象にする
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                                selected = pendingEngine == id,
                                                onClick = { pendingEngine = id },
                                                role = androidx.compose.ui.semantics.Role.RadioButton,
                                            ),
                                        ) {
                                            RadioButton(selected = pendingEngine == id, onClick = null)
                                            Text(label, modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                                // 思考時間
                                Column {
                                    // 自動解析で1手あたりに使う時間（単発の解析は停止するまで考え続ける）。
                                    // 短い時間ほど細かく選べるよう、スライダーは対数目盛り（倍になるごとに同じ距離）で連続的に動かし、
                                    // 値は0.01秒単位に丸める。つまみは丸めた値ではなく指の位置をそのまま追うので、滑らかに動く。
                                    // 以前の版で保存した半端な値 (ms) もそのまま使用し、スライダーを動かしたときだけ丸める。
                                    var thinkSliderPos by remember { mutableFloatStateOf(thinkTimeToSlider(pendingTimeMs)) }
                                    // 表示は常に小数2桁 ("1.00") にし、数字も等幅にして、値によって行の長さ（折り返し）が変わらないようにする
                                    val thinkTimeSec = "%.2f".format(java.util.Locale.US, pendingTimeMs / 1000.0)
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(stringResource(R.string.settings_think_time_label), style = MaterialTheme.typography.labelMedium)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = thinkTimeSec,
                                            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Text(stringResource(R.string.settings_think_time_unit), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Slider(
                                        value = thinkSliderPos,
                                        onValueChange = {
                                            thinkSliderPos = it
                                            pendingTimeMs = sliderToThinkTime(it)
                                        },
                                        valueRange = 0f..1f
                                    )
                                }
                                
                                // 候補手 (MultiPV)
                                Column {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(stringResource(R.string.settings_multipv_label), style = MaterialTheme.typography.labelMedium)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(text = pendingMultiPv.toString(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Slider(
                                        value = pendingMultiPv.toFloat(),
                                        onValueChange = { pendingMultiPv = it.roundToInt() },
                                        valueRange = 1f..3f,
                                        steps = 1
                                    )
                                }
                                
                                // スレッド数
                                Column {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(stringResource(R.string.settings_threads_label), style = MaterialTheme.typography.labelMedium)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(text = pendingThreads.toString(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                                    }
                                    if (maxThreads > 1) {
                                        Slider(
                                            value = pendingThreads.toFloat(),
                                            onValueChange = { pendingThreads = it.roundToInt() },
                                            valueRange = 1f..maxThreads.toFloat(),
                                            steps = maxThreads - 2
                                        )
                                    }
                                }

                                // レイアウト
                                Column {
                                    Text(stringResource(R.string.settings_layout_label), style = MaterialTheme.typography.labelMedium)
                                    listOf(
                                        LAYOUT_AUTO to R.string.settings_layout_auto,
                                        LAYOUT_PORTRAIT to R.string.settings_layout_portrait,
                                        LAYOUT_SQUARE to R.string.settings_layout_square,
                                        LAYOUT_LANDSCAPE to R.string.settings_layout_landscape,
                                    ).forEach { (id, label) ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                                selected = pendingLayout == id,
                                                onClick = { pendingLayout = id },
                                                role = androidx.compose.ui.semantics.Role.RadioButton,
                                            ),
                                        ) {
                                            RadioButton(selected = pendingLayout == id, onClick = null)
                                            Text(stringResource(label), modifier = Modifier.weight(1f))
                                        }
                                    }
                                }

                                // 実戦の次の手の矢印。文字の部分をタップしても切り替わるよう、行全体を対象にする
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                                        value = pendingShowNextMoveArrow,
                                        onValueChange = { pendingShowNextMoveArrow = it },
                                        role = androidx.compose.ui.semantics.Role.Checkbox,
                                    ),
                                ) {
                                    Checkbox(checked = pendingShowNextMoveArrow, onCheckedChange = null)
                                    Text(stringResource(R.string.settings_next_move_arrow), modifier = Modifier.weight(1f))
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                analysisTimeMs = pendingTimeMs
                                multiPvCount = pendingMultiPv
                                threadCount = pendingThreads
                                layoutMode = pendingLayout
                                showNextMoveArrow = pendingShowNextMoveArrow
                                prefs.edit().putLong("analysis_time", analysisTimeMs)
                                    .putString("layout_mode", layoutMode)
                                    .putBoolean("show_next_move_arrow", showNextMoveArrow)
                                    .putInt("multi_pv", multiPvCount)
                                    .putInt("thread_count", threadCount)
                                    .putString("selected_engine", pendingEngine)
                                    .apply()
                                if (pendingEngine != selectedEngine) {
                                    isAnalysisMode = false
                                    isAutoAnalysis = false
                                    isEngineReady = false
                                    val old = engine
                                    old.onOutputReceived = null
                                    selectedEngine = pendingEngine
                                    engine = createEngine(this@MainActivity, pendingEngine)
                                    // stop() はプロセスの終了を待つのでメインスレッドを避ける
                                    coroutineScope.launch(Dispatchers.IO) { old.stop() }
                                } else {
                                    if (isEngineReady) {
                                        // USI では探索中の setoption は想定されていない（探索中は反映されない）ので、
                                        // 探索を止めてから設定し、解析・対局中なら今の局面で探索し直す
                                        engine.sendCommand("stop")
                                        engine.sendCommand("setoption name MultiPV value $multiPvCount")
                                        engine.sendCommand("setoption name Threads value $threadCount")
                                        if (isAnalysisMode || isAutoAnalysis || humanPlayer != null) searchRestartKey++
                                    }
                                }
                                showSettingsDialog = false
                            }) { Text(stringResource(R.string.settings_save)) }
                        }
                    )
                }

                if (showHistoryDialog) {
                    val historyEntries = remember { mutableStateListOf<KifuHistoryEntry>() }
                    var searchQuery by remember { mutableStateOf("") }
                    LaunchedEffect(Unit) {
                        val loaded = withContext(Dispatchers.IO) {
                            KifuHistoryManager.loadIndex(this@MainActivity)
                        }
                        historyEntries.clear()
                        historyEntries.addAll(loaded)
                    }
                    val filteredEntries by remember {
                        derivedStateOf {
                            val q = searchQuery.trim()
                            if (q.isBlank()) historyEntries.toList()
                            else historyEntries.filter { e ->
                                e.senteName.contains(q, ignoreCase = true) ||
                                e.goteName.contains(q, ignoreCase = true) ||
                                e.displayDate.contains(q)
                            }
                        }
                    }
                    Dialog(onDismissRequest = { showHistoryDialog = false }) {
                        Surface(
                            shape = MaterialTheme.shapes.extraLarge,
                            tonalElevation = 6.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text(stringResource(R.string.history_search_placeholder)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large
                                )
                                if (filteredEntries.isEmpty()) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            if (historyEntries.isEmpty()) stringResource(R.string.history_empty_no_games) else stringResource(R.string.history_empty_no_matches),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                } else {
                                    LazyColumn(
                                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        items(filteredEntries, key = { it.id }) { entry ->
                                            val isDeleted = entry.deletedAt != null
                                            Surface(
                                                // ゴミ箱に入れた棋譜は開けない（戻してから開く）
                                                enabled = !isDeleted,
                                                onClick = {
                                                    coroutineScope.launch {
                                                        val root = withContext(Dispatchers.IO) {
                                                            KifuHistoryManager.bumpToTop(this@MainActivity, entry.id)
                                                            KifuHistoryManager.loadKifu(this@MainActivity, entry.id)
                                                        }
                                                        if (root != null) {
                                                            engine.sendCommand("stop")
                                                            isAnalysisMode = false; isAutoAnalysis = false; humanPlayer = null
                                                            currentNode = root
                                                            senteName = entry.senteName
                                                            goteName = entry.goteName
                                                            gameResult = entry.gameResult
                                                            gameDate = entry.gameDate
                                                            // この棋譜を直したら、同じ履歴を上書きする
                                                            historyId = entry.id
                                                            pvList.clear(); pvUsiList.clear()
                                                            pinnedPvList = emptyMap(); pinnedPvUsiList = emptyMap()
                                                            pvBranchPath = null
                                                            analysisHistory.clear(); analysisUsiHistory.clear()
                                                            selectedSquare = null; selectedHandPiece = null
                                                            prefs.edit()
                                                                .putString("current_tree", kifuTreeToJson(root).toString())
                                                                .putString("sente_name", entry.senteName)
                                                                .putString("gote_name", entry.goteName)
                                                                .putString("game_result", entry.gameResult)
                                                                .putString("game_date", entry.gameDate)
                                                                .putString("history_id", entry.id)
                                                                .apply()
                                                            showHistoryDialog = false
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = MaterialTheme.shapes.medium,
                                                color = MaterialTheme.colorScheme.surfaceVariant
                                            ) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                Column(modifier = Modifier
                                                    .weight(1f)
                                                    .alpha(if (isDeleted) 0.38f else 1f)
                                                    .padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
                                                    Row(modifier = Modifier.fillMaxWidth()) {
                                                        Text(
                                                            "▲${entry.senteName}",
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(0.5f)
                                                        )
                                                        Text(
                                                            "△${entry.goteName}",
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(0.5f)
                                                        )
                                                    }
                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalAlignment = Alignment.Bottom
                                                    ) {
                                                        Text(entry.displayDate,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                        if (entry.moveCount > 0) {
                                                            Text(stringResource(R.string.history_move_count, entry.moveCount),
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                        }
                                                        if (entry.gameResult.isNotEmpty()) {
                                                            Text(localizeGameResult(this@MainActivity, entry.gameResult),
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.primary)
                                                        }
                                                    }
                                                }
                                                // 削除はゴミ箱に入れるだけで、24時間以内なら戻せる
                                                IconButton(onClick = {
                                                    val idx = historyEntries.indexOfFirst { it.id == entry.id }
                                                    if (idx >= 0) historyEntries[idx] = entry.copy(
                                                        deletedAt = if (isDeleted) null else System.currentTimeMillis())
                                                    if (!isDeleted) {
                                                        Toast.makeText(this@MainActivity, R.string.history_deleted_toast, Toast.LENGTH_SHORT).show()
                                                    }
                                                    coroutineScope.launch(Dispatchers.IO) {
                                                        KifuHistoryManager.setDeleted(this@MainActivity, entry.id, !isDeleted)
                                                    }
                                                }) {
                                                    if (isDeleted) Icon(painterResource(R.drawable.undo_24px), stringResource(R.string.history_restore))
                                                    else Icon(painterResource(R.drawable.delete_24px), stringResource(R.string.history_delete))
                                                }
                                                }
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(onClick = { showHistoryDialog = false }) { Text(stringResource(R.string.history_close)) }
                                }
                            }
                        }
                    }
                }

                kifuIoMessage?.let { msg ->
                    AlertDialog(
                        onDismissRequest = { kifuIoMessage = null },
                        title = { Text(stringResource(R.string.menu_history)) },
                        text = { Text(msg) },
                        confirmButton = {
                            TextButton(onClick = { kifuIoMessage = null }) { Text("OK") }
                        }
                    )
                }

                editingPlayerMark?.let { mark ->
                    val imageEdit = editState?.takeIf { it.fromImage }
                    val currentName = if (imageEdit != null) (if (mark == "▲") imageEdit.senteName ?: "" else imageEdit.goteName ?: "")
                        else if (mark == "▲") senteName else goteName
                    var editText by remember(mark) { mutableStateOf(currentName) }
                    AlertDialog(
                        onDismissRequest = { editingPlayerMark = null },
                        title = { Text(if (mark == "▲") stringResource(R.string.player_name_dialog_title_sente) else stringResource(R.string.player_name_dialog_title_gote)) },
                        text = {
                            OutlinedTextField(
                                value = editText,
                                onValueChange = { editText = it },
                                singleLine = true
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                if (imageEdit != null) {
                                    // 読み取った名前を直す (局面編集を完了したときに棋譜の名前になる)
                                    val n = editText.trim().ifEmpty { null }
                                    if (mark == "▲") imageEdit.senteName = n else imageEdit.goteName = n
                                } else if (mark == "▲") {
                                    senteName = editText
                                    prefs.edit().putString("sente_name", editText).apply()
                                } else {
                                    goteName = editText
                                    prefs.edit().putString("gote_name", editText).apply()
                                }
                                if (imageEdit == null) saveKifu(currentNode)
                                editingPlayerMark = null
                            }) { Text("OK") }
                        },
                        dismissButton = {
                            TextButton(onClick = { editingPlayerMark = null }) { Text(stringResource(R.string.dialog_cancel)) }
                        }
                    )
                }

                promotionPendingBy?.let { move ->
                    Popup(alignment = Alignment.Center, properties = PopupProperties(focusable = true)) {
                        Surface(
                            shape = MaterialTheme.shapes.extraLarge,
                            tonalElevation = 6.dp,
                            shadowElevation = 6.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val usi = "${9 - move.from.second}${('a' + move.from.first)}${9 - move.to.second}${('a' + move.to.first)}+"
                                        val label = formatUsiMove(usi, boardState, currentNode.lastTo)
                                        executeMove(move.from, move.to, move.piece, move.captured, true, currentNode, label, false, saveKifu) { currentNode = it }
                                        promotionPendingBy = null
                                    },
                                    shape = MaterialTheme.shapes.large,
                                    modifier = Modifier.size(width = 100.dp, height = 56.dp)
                                ) { Text(stringResource(R.string.promote_button), style = MaterialTheme.typography.titleMedium) }
                                FilledTonalButton(
                                    onClick = {
                                        val usi = "${9 - move.from.second}${('a' + move.from.first)}${9 - move.to.second}${('a' + move.to.first)}"
                                        val label = formatUsiMove(usi, boardState, currentNode.lastTo)
                                        executeMove(move.from, move.to, move.piece, move.captured, false, currentNode, label, false, saveKifu) { currentNode = it }
                                        promotionPendingBy = null
                                    },
                                    shape = MaterialTheme.shapes.large,
                                    modifier = Modifier.size(width = 100.dp, height = 56.dp)
                                ) { Text(stringResource(R.string.do_not_promote_button), style = MaterialTheme.typography.titleMedium) }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun getRootNode(node: KifuNode): KifuNode {
        var p = node; while (p.parent != null) p = p.parent!!; return p
    }

    private fun playPvBranch(
        rank: Int,
        pvList: Map<Int, String>,
        pvUsiList: Map<Int, List<String>>,
        pinnedPvList: Map<Int, String>,
        pinnedPvUsiList: Map<Int, List<String>>,
        pvBranchPath: List<KifuNode>?,
        currentNode: KifuNode,
        engine: UsiEngineInterface,
        onUpdate: (Map<Int, String>, Map<Int, List<String>>, KifuNode, List<KifuNode>, Boolean) -> Unit
    ) {
        val activePvList: Map<Int, String>
        val activeUsiList: Map<Int, List<String>>
        val branchPoint: KifuNode

        if (pinnedPvList.isEmpty()) {
            // 初回タップ：現在の解析結果をピンしてcurrentNodeを分岐起点にする
            activePvList = pvList.toMap()
            activeUsiList = pvUsiList.toMap()
            branchPoint = currentNode
            engine.sendCommand("stop")
        } else {
            // 別カードへ切替：ピン済みデータを使い、元の分岐起点から作り直す
            activePvList = pinnedPvList
            activeUsiList = pinnedPvUsiList
            branchPoint = pvBranchPath?.firstOrNull()?.parent ?: currentNode
        }

        val usi = activeUsiList[rank] ?: return
        var p = branchPoint
        val branchNodes = mutableListOf<KifuNode>()

        usi.forEach { m ->
            var newSenteHand = p.senteHand
            var newGoteHand = p.goteHand
            if (m.length >= 4 && m[1] == '*') {
                val type = when (m[0]) {
                    'P' -> PieceType.PAWN; 'L' -> PieceType.LANCE; 'N' -> PieceType.KNIGHT
                    'S' -> PieceType.SILVER; 'G' -> PieceType.GOLD
                    'B' -> PieceType.BISHOP; 'R' -> PieceType.ROOK; else -> null
                }
                if (type != null) {
                    if (p.currentPlayer == Player.SENTE) newSenteHand = newSenteHand.toMutableMap().apply { this[type] = (this[type] ?: 1) - 1 }.filterValues { it > 0 }
                    else newGoteHand = newGoteHand.toMutableMap().apply { this[type] = (this[type] ?: 1) - 1 }.filterValues { it > 0 }
                }
            } else if (m.length >= 4) {
                val toPos = Pair(m[3] - 'a', 9 - (m[2] - '0'))
                val captured = p.board[toPos]
                if (captured != null && captured.type != PieceType.KING) {
                    if (p.currentPlayer == Player.SENTE) newSenteHand = newSenteHand.toMutableMap().apply { this[captured.type] = (this[captured.type] ?: 0) + 1 }
                    else newGoteHand = newGoteHand.toMutableMap().apply { this[captured.type] = (this[captured.type] ?: 0) + 1 }
                }
            }
            val b = applyUsiMove(m, p.board, p.currentPlayer)
            val l = formatUsiMove(m, p.board, p.lastTo)
            val sym = if (p.currentPlayer == Player.SENTE) "▲" else "△"
            val lastFrom = if (m.length >= 4 && m[1] != '*') Pair(m[1] - 'a', 9 - (m[0] - '0')) else null
            val lastTo   = if (m.length >= 4) Pair(m[3] - 'a', 9 - (m[2] - '0')) else null

            // 同じrankのPVノードのみ再利用（別rankは別ノードで色を維持）
            val existing = p.children.find { it.moveLabel == "$sym$l" && it.pvColorIndex == rank && it.isPvBranch }
            val n = existing ?: KifuNode(b, newSenteHand, newGoteHand, if (p.currentPlayer == Player.SENTE) Player.GOTE else Player.SENTE, "$sym$l", p, lastFrom, lastTo, isPvBranch = true, pvColorIndex = rank).also { p.children.add(it) }
            branchNodes.add(n)
            p = n
        }
        // 最初の1手目へジャンプ
        val targetNode = branchNodes.firstOrNull() ?: branchPoint
        onUpdate(activePvList, activeUsiList, targetNode, branchNodes.toList(), false)
    }

    private fun handleSquareClick(
        row: Int, col: Int, boardState: Map<Pair<Int, Int>, Piece>, currentPlayer: Player,
        selectedSquare: Pair<Int, Int>?, selectedHandPiece: Pair<Player, PieceType>?, currentNode: KifuNode,
        onSaveRequested: (KifuNode) -> Unit,
        onUpdate: (Pair<Int, Int>?, Pair<Player, PieceType>?, KifuNode?, PendingMove?) -> Unit
    ) {
        val clickedPos = Pair(row, col)
        if (selectedHandPiece != null) {
            if (selectedHandPiece.first == currentPlayer && isLegalDrop(boardState, selectedHandPiece.second, currentPlayer, clickedPos)) {
                val (player, type) = selectedHandPiece
                val moveLabel = "${9 - col}${rowToKanji('a' + row)}${type.label}打"
                executeMove(null, clickedPos, Piece(type, player), null, false, currentNode, moveLabel, false, onSaveRequested) { onUpdate(null, null, it, null) }
            } else {
                // 打てないマスなら選択を解除する。自分の駒をタップしたときはその駒を選び直す
                val piece = boardState[clickedPos]
                onUpdate(if (piece != null && piece.owner == currentPlayer) clickedPos else null, null, null, null)
            }
        } else {
            val currentSelected = selectedSquare
            if (currentSelected == null) {
                val piece = boardState[clickedPos]
                if (piece != null && piece.owner == currentPlayer) onUpdate(clickedPos, null, null, null)
            } else {
                if (currentSelected == clickedPos) onUpdate(null, null, null, null)
                else {
                    val movingPiece = boardState[currentSelected]
                    val targetPiece = boardState[clickedPos]
                    if (movingPiece != null && movingPiece.owner == currentPlayer && movingPiece.owner != targetPiece?.owner) {
                        // 王手放置になる手は指せない
                        if (isLegalBoardMove(boardState, currentSelected, clickedPos)) {
                            val canPromote = !movingPiece.isPromoted && movingPiece.type.promotedLabel != null
                            val isSenteZone = clickedPos.first <= 2 || currentSelected.first <= 2
                            val isGoteZone = clickedPos.first >= 6 || currentSelected.first >= 6
                            val enteringZone = if (movingPiece.owner == Player.SENTE) isSenteZone else isGoteZone
                            // 成らないと行き所のない駒になる場合は、選ばせずに成る
                            val mustPromote = canPromote && isDeadSquare(movingPiece.type, movingPiece.owner, clickedPos.first)
                            if (canPromote && enteringZone && !mustPromote) onUpdate(null, null, null, PendingMove(currentSelected, clickedPos, movingPiece, targetPiece))
                            else {
                                val usi = "${9-currentSelected.second}${('a'+currentSelected.first)}${9-clickedPos.second}${('a'+clickedPos.first)}${if (mustPromote) "+" else ""}"
                                val moveLabel = formatUsiMove(usi, boardState, currentNode.lastTo)
                                executeMove(currentSelected, clickedPos, movingPiece, targetPiece, mustPromote, currentNode, moveLabel, false, onSaveRequested) { onUpdate(null, null, it, null) }
                            }
                        }
                    } else if (targetPiece?.owner == movingPiece?.owner) onUpdate(clickedPos, null, null, null)
                }
            }
        }
    }
}

/**
 * エンジン準備完了のポップアップ本体。Surface は背後へのタッチを遮るため、Box + background で描画する。
 * @param bannerRes 評価関数に付属するバナー画像 (あれば背景に半透明でクロップ表示する)
 */
@Composable
fun EngineReadyToast(engineName: String, bannerRes: Int? = null) {
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier = Modifier
            .padding(horizontal = 32.dp)
            // 横長の画面で画面いっぱいに広げると、バナーの絵の上下が大きく切れて何の絵か分からなくなるので、幅を抑える
            .widthIn(max = 480.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.4f))
            .then(if (bannerRes != null) Modifier.fillMaxWidth().heightIn(min = 72.dp) else Modifier),
        contentAlignment = Alignment.CenterStart
    ) {
        if (bannerRes != null) {
            Image(
                painter = painterResource(bannerRes),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.6f,
                modifier = Modifier.matchParentSize()
            )
        }
        Text(
            text = stringResource(R.string.engine_ready_toast, engineName),
            color = if (bannerRes != null) Color.White else MaterialTheme.colorScheme.inverseOnSurface,
            style = MaterialTheme.typography.bodyMedium.copy(
                // バナーの明るい部分の上でも読めるように影を付ける
                shadow = if (bannerRes != null) Shadow(Color.Black, blurRadius = 6f) else null
            ),
            fontWeight = if (bannerRes != null) FontWeight.Bold else null,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
        )
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
fun MainScreenPreview() {
    val emptyHand = emptyMap<PieceType, Int>()
    val senteHand = mapOf(PieceType.PAWN to 2, PieceType.GOLD to 1)
    val board = createInitialBoard()
    val root = KifuNode(board, emptyHand, emptyHand, Player.SENTE, "開始局面")
    val n1 = KifuNode(board, emptyHand, emptyHand, Player.GOTE, "▲7六歩", root)
    val n2 = KifuNode(board, senteHand, emptyHand, Player.SENTE, "△3四歩", n1)
    val path = listOf(root, n1, n2)
    n1.evalScore = 120; n2.evalScore = -80
    val pvText = "評価: +120 (先手指しやすい)\n読み筋: ▲2六歩 △3二金 ▲2五歩"

    ShogiGUITheme {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            bottomBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        KifuTreeSection(n1, path) {}
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(onClick = {}, modifier = Modifier.weight(0.3f).height(72.dp), shape = MaterialTheme.shapes.extraLarge) {
                                Text("クリップボードから読込", style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.basicMarquee())
                            }
                            OutlinedButton(onClick = {}, modifier = Modifier.weight(0.3f).height(72.dp), shape = MaterialTheme.shapes.extraLarge) {
                                Text("解析", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(onClick = {}, modifier = Modifier.weight(0.3f).height(72.dp), shape = MaterialTheme.shapes.extraLarge) {
                                Text("反転", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(onClick = {}, modifier = Modifier.weight(0.3f).height(72.dp), shape = MaterialTheme.shapes.extraLarge) {
                                Text("本譜", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            // プレビューは静的描画で onSizeChanged の結果が反映されないため、
            // Scaffold の innerPadding (= bottomBar の高さ) で準備完了ポップアップを配置する
            Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                PlayerStatusSection("後手太郎", "△", false, emptyHand, null, Player.SENTE, false, handOnTop = false, gameResult = "") {}
                ShogiBoard(board, Pair(6, 4), { _, _ -> }, modifier = Modifier.padding(16.dp), lastFrom = Pair(6, 4), lastTo = Pair(4, 4))
                PlayerStatusSection("先手花子", "▲", true, senteHand, null, Player.SENTE, false, handOnTop = true, gameResult = "") {}
                Column(modifier = Modifier.padding(8.dp)) {
                    PvInfoCard(1, 1, pvText, "", ringColor = actualMoveRingColor(Player.SENTE)) {}
                    PvInfoCard(2, 2, "評価: +80 (互角)\n読み筋: ▲7八金 △8四歩", "") {}
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = innerPadding.calculateBottomPadding() + 8.dp)
            ) {
                EngineReadyToast("TsuyouraOu11micro・YaneuraOu 9.80git", R.drawable.banner_tsuyou11micro)
            }
            }
        }
    }
}

// 設定の思考時間（自動解析で1手に使う時間 [ms]）とスライダー位置 (0..1) の対応。対数目盛りで 0.05秒〜5秒
private const val minThinkTimeMs = 50L
private const val maxThinkTimeMs = 5000L
private fun thinkTimeToSlider(ms: Long): Float {
    val t = ms.coerceIn(minThinkTimeMs, maxThinkTimeMs).toDouble()
    return (kotlin.math.ln(t / minThinkTimeMs) / kotlin.math.ln(maxThinkTimeMs.toDouble() / minThinkTimeMs)).toFloat()
}
private fun sliderToThinkTime(pos: Float): Long {
    val t = minThinkTimeMs * Math.pow(maxThinkTimeMs.toDouble() / minThinkTimeMs, pos.coerceIn(0f, 1f).toDouble())
    // 0.01秒単位に丸める
    return (Math.round(t / 10.0) * 10).coerceIn(minThinkTimeMs, maxThinkTimeMs)
}

// 左上のハンバーガーメニューボタン (Gemini アプリ風: 白い丸に細い縁取りと淡い影)
// 画面下の大きなボタン（アイコンと短い名前）
@Composable
private fun RowScope.BarButton(
    icon: @Composable () -> Unit,
    label: String,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.weight(0.3f).height(72.dp),
        enabled = enabled,
        shape = MaterialTheme.shapes.extraLarge,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (highlighted) MaterialTheme.colorScheme.tertiaryContainer else Color.Transparent
        )
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.basicMarquee())
        }
    }
}

// 設定のレイアウトの値 (SharedPreferences の layout_mode)
private const val LAYOUT_AUTO = "auto"
private const val LAYOUT_PORTRAIT = "portrait"
private const val LAYOUT_SQUARE = "square"
private const val LAYOUT_LANDSCAPE = "landscape"

// 最大化して盤の横に並べるときの、左の列のボタンの大きさ
private val MAX_SIDE_BUTTON = 56.dp

// 最大化したときの盤のマスの幅と、盤の左右にボタンと対局者を置くか (false なら上下に積む)
private class MaxLayout(val cell: Dp, val side: Boolean)

// 最大化したときの並べ方を決める。上下に積む並べ方 (縦長の画面向き) と、盤の右に対局者とボタンを置く
// 並べ方 (横長の画面向き) の両方で、収まる一番大きいマスの幅を求め、盤が大きくなる方を使う
private fun computeMaxLayout(maxWidth: Dp, maxHeight: Dp, nameHeight: Dp, extraHeight: Dp): MaxLayout {
    val gap = 8.dp
    val sideButton = 48.dp
    // 持ち駒 (最大7種類) を幅 width に盤の駒と同じ大きさで並べたときの高さ (余白 4dp ずつを含む)
    fun handHeight(width: Dp, cell: Dp): Dp {
        val perRow = ((width - 8.dp) / (cell + 4.dp)).toInt().coerceAtLeast(1)
        val rows = (7 + perRow - 1) / perRow
        return cell / boardCellAspect * rows + 8.dp
    }
    val stackControlsHeight = 56.dp
    // 上側の対局者の右に置く元に戻すボタンの幅
    val restoreWidth = 48.dp
    // 横に並べるときの左の列 (メニュー・前後の手・反転) の高さと、右の列の最小の幅 (名前が収まる幅)
    val sideButtonsHeight = 48.dp * 2 + MAX_SIDE_BUTTON * 2 + gap * 3
    val minSideWidth = 200.dp
    // 上下に積む: [メニュー | 上の対局者 | 元に戻す] / 盤 / [反転 | 下の対局者] / 前後の手の行
    fun stackFits(cell: Dp): Boolean {
        val boardWidth = cell * 9 + boardExtraWidth
        if (boardWidth > maxWidth) return false
        val players = (nameHeight + handHeight(maxWidth - sideButton - restoreWidth - gap * 2, cell)) * 2
        return players + boardHeightForWidth(boardWidth, extraHeight) + stackControlsHeight + gap * 3 <= maxHeight
    }
    // 横に並べる: [メニュー・前後の手・反転] 盤 [上の対局者と元に戻す / 手数 / 下の対局者]
    fun sideFits(cell: Dp): Boolean {
        if (sideButtonsHeight > maxHeight) return false
        val boardWidth = cell * 9 + boardExtraWidth
        if (boardHeightForWidth(boardWidth, extraHeight) > maxHeight) return false
        val sideWidth = maxWidth - MAX_SIDE_BUTTON - boardWidth - gap * 2
        if (sideWidth < minSideWidth) return false
        val players = (nameHeight + handHeight(sideWidth - restoreWidth, cell)) * 2
        return players + 24.dp + gap * 2 <= maxHeight
    }
    // 一番大きく入るマスの幅を 0.5dp 刻みで探す
    fun largest(fits: (Dp) -> Boolean): Dp {
        var c = ((maxWidth - boardExtraWidth) / 9).coerceAtLeast(0.dp)
        while (c > 8.dp && !fits(c)) c -= 0.5.dp
        return c
    }
    val stackCell = largest(::stackFits)
    val sideCell = largest(::sideFits)
    return if (sideCell > stackCell) MaxLayout(sideCell, true) else MaxLayout(stackCell, false)
}

// 最大化したときの前の手・次の手のボタン（長押しで連続）。押しやすいよう高さ 56dp の横長にする
@Composable
private fun MaxNavButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val container = MaterialTheme.colorScheme.secondaryContainer
    val content = MaterialTheme.colorScheme.onSecondaryContainer
    Box(
        modifier = modifier
            .height(56.dp)
            .clip(CircleShape)
            .background(if (enabled) container else container.copy(alpha = 0.4f))
            .repeatingClickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = if (enabled) content else content.copy(alpha = 0.38f), modifier = Modifier.size(28.dp))
    }
}

// 盤の上に重ねるボタンの周りをぼかしたように白くして、重なっている間はそれが分かるようにする
@Composable
private fun floatingHalo(overContent: Boolean): Modifier {
    val haloAlpha by animateFloatAsState(if (overContent) 1f else 0f, label = "buttonHalo")
    val haloColor = MaterialTheme.colorScheme.surface
    return Modifier.drawBehind {
        if (haloAlpha > 0f) {
            val button = size.minDimension / 2
            val halo = button + 16.dp.toPx()
            drawCircle(
                Brush.radialGradient(
                    button / halo to haloColor.copy(alpha = 0.85f),
                    1f to haloColor.copy(alpha = 0f),
                    center = center, radius = halo,
                ),
                radius = halo, alpha = haloAlpha,
            )
        }
    }
}

// 盤の左下に置く反転ボタン。メニューボタンと同じ形
@Composable
private fun FlipButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 1.dp,
        modifier = modifier.size(48.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.rotate_right_24px), stringResource(R.string.action_flip))
        }
    }
}

@Composable
private fun MenuButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = androidx.compose.foundation.shape.CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 1.dp,
        modifier = modifier.size(48.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Menu, stringResource(R.string.menu_content_description))
        }
    }
}

// 画面全体を覆うメニュー (Gemini アプリ風)。左上にアプリ名、右上に ×。
// 左へスワイプすると指に付いて動き、十分に動かすか素早く払うと閉じる
@Composable
private fun FullScreenMenu(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    var dragX by remember { mutableFloatStateOf(0f) }
    var widthPx by remember { mutableIntStateOf(0) }
    Surface(
        // うっすら半透明にして、後ろの盤面が透けて見えるようにする
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { widthPx = it.width }
            .offset { androidx.compose.ui.unit.IntOffset(dragX.roundToInt(), 0) }
            .draggable(
                orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                state = androidx.compose.foundation.gestures.rememberDraggableState { d -> dragX = (dragX + d).coerceAtMost(0f) },
                onDragStopped = { velocity ->
                    if (dragX < -widthPx * 0.25f || velocity < -1500f) onClose()
                    else androidx.compose.animation.core.animate(dragX, 0f) { v, _ -> dragX = v }
                }
            )
    ) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.history_close)) }
            }
            val scroll = rememberScrollState()
            val scope = rememberCoroutineScope()
            Box(modifier = Modifier.weight(1f)) {
                Column(modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 8.dp), content = content)
                // まだ下に項目があるときは、下端を背景へ溶けるようにぼかし、下へ送る丸いボタンをバネで弾ませて出す
                val more = scroll.canScrollForward
                val fade by androidx.compose.animation.core.animateFloatAsState(if (more) 1f else 0f, label = "menuFade")
                val bg = MaterialTheme.colorScheme.surface
                Box(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(96.dp)
                        .graphicsLayer { alpha = fade }
                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(bg.copy(alpha = 0f), bg)))
                )
                androidx.compose.animation.AnimatedVisibility(
                    visible = more,
                    enter = androidx.compose.animation.scaleIn(
                        androidx.compose.animation.core.spring(dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy, stiffness = androidx.compose.animation.core.Spring.StiffnessMedium),
                        initialScale = 0.4f
                    ) + androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.scaleOut(targetScale = 0.4f) + androidx.compose.animation.fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                ) {
                    // 出ている間は、ときどき下へ跳ねてバネで戻る動きを繰り返し、下に続きがあることを知らせる
                    val hop = remember { androidx.compose.animation.core.Animatable(0f) }
                    LaunchedEffect(Unit) {
                        kotlinx.coroutines.delay(500)
                        while (true) {
                            hop.animateTo(12f, androidx.compose.animation.core.tween(160))
                            hop.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.25f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow))
                            kotlinx.coroutines.delay(1200)
                        }
                    }
                    FilledTonalIconButton(
                        onClick = { scope.launch { scroll.animateScrollTo(scroll.maxValue) } },
                        modifier = Modifier.offset { androidx.compose.ui.unit.IntOffset(0, hop.value.dp.roundToPx()) }.size(48.dp)
                    ) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = stringResource(R.string.menu_scroll_more)) }
                }
            }
        }
    }
}

// メニューの1項目
@Composable
private fun MenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, text: @Composable () -> Unit, enabled: Boolean = true, onClick: () -> Unit) =
    MenuItem({ Icon(icon, contentDescription = null) }, text, enabled, onClick)

@Composable
private fun MenuItem(icon: @Composable () -> Unit, text: @Composable () -> Unit, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = androidx.compose.foundation.shape.CircleShape, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
        // 使えないときはグレーアウトする
        val contentColor = LocalContentColor.current.let { if (enabled) it else it.copy(alpha = 0.38f) }
        CompositionLocalProvider(LocalContentColor provides contentColor) {
        Row(
            modifier = Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            icon()
            ProvideTextStyle(MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp)) { text() }
        }
        }
    }
}

// 先手・後手の印 (▲ △) をアイコンの代わりに表示する。色はほかの項目のアイコンと同じ
@Composable
private fun MarkIcon(mark: String) {
    // ほかの項目のアイコンと同じ 24dp の枠に収めて、項目名の位置をそろえる
    Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        Text(mark, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

// 削除した1手（とその先）。削除前は parent.children の index の位置にあった
class DeletedNode(val parent: KifuNode, val node: KifuNode, val index: Int)

// 「最終手を削除」または「分岐を削除」1回分で消したものすべてと、その局面の解析結果
class Deletion(
    val nodes: List<DeletedNode>,
    val pv: Map<KifuNode, Map<Int, String>>,
    val usi: Map<KifuNode, Map<Int, List<String>>>,
    val isLastMove: Boolean
)
