package com.simtv.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.recyclerview.widget.LinearLayoutManager
import com.simtv.app.data.ChannelRepository
import com.simtv.app.data.ChannelRepository.Source
import com.simtv.app.data.M3uParser
import com.simtv.app.databinding.ActivityMainBinding
import com.simtv.app.databinding.RowSettingBinding
import com.simtv.app.model.Channel
import com.simtv.app.ui.ChannelListAdapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private enum class PanelMode { NONE, CHANNELS, SETTINGS }

    private lateinit var binding: ActivityMainBinding
    private lateinit var repo: ChannelRepository
    private lateinit var adapter: ChannelListAdapter

    private var player: ExoPlayer? = null
    private var channels: List<Channel> = emptyList()
    private var currentIndex = -1
    private var urlIndex = 0
    private var retryCount = 0
    private var hasRenderedCurrent = false
    private var currentStatusMeta = "正在连接…"

    private var panelMode = PanelMode.NONE
    private var activeGroup = M3uParser.GROUP_CCTV
    private var isForeground = false
    private var sourceJob: Job? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val handledKeys = mutableSetOf<Int>()
    private var numberBuffer = ""

    private var osdHideToken = 0
    private var volumeHideToken = 0
    private var messageHideToken = 0
    private var numberToken = 0
    private var retryToken = 0

    private val versionName: String by lazy {
        try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.0"
        } catch (e: Exception) {
            "1.0.0"
        }
    }

    private val openDocLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                importLocalFile(uri)
            } else if (panelMode == PanelMode.SETTINGS) {
                focusSettingRow(1)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupWindow()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        repo = ChannelRepository(this)
        setupPlayer()
        setupChannelPanel()
        startInitial()
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        player?.play()
    }

    override fun onPause() {
        isForeground = false
        player?.pause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        sourceJob?.cancel()
        binding.playerView.player = null
        player?.release()
        player = null
        super.onDestroy()
    }

    // ---------------- 窗口与播放器 ----------------

    private fun setupWindow() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun setupPlayer() {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(Const.USER_AGENT)
            .setConnectTimeoutMs(5_000)
            .setReadTimeoutMs(8_000)
            .setAllowCrossProtocolRedirects(true)
        // 快速失败：不在播放器内部静默重试，交给应用的备用线路 / 自动重试逻辑处理
        val errorPolicy = object : DefaultLoadErrorHandlingPolicy() {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
                C.TIME_UNSET
        }
        val sourceFactory = DefaultMediaSourceFactory(httpFactory)
            .setLoadErrorHandlingPolicy(errorPolicy)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(2_000, 15_000, 600, 1_200)
            .build()
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(sourceFactory)
            .setLoadControl(loadControl)
            .build()
        p.setAudioAttributes(audioAttributes, true)
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> handleBuffering()
                    Player.STATE_READY -> handleReady()
                    Player.STATE_ENDED -> handleStreamFailure("直播流已结束")
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                handleStreamFailure(describeError(error))
            }
        })

        player = p
        binding.playerView.player = p
        binding.playerView.useController = false
    }

    private fun describeError(error: PlaybackException): String = when (error.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "连接超时"
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "无法连接到服务器"
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "直播源返回错误状态"
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "直播源地址无效"
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "无法访问直播源"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "直播流格式异常"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> "不支持的直播流格式"
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED -> "视频解码失败"
        else -> "无法播放该直播源"
    }

    // ---------------- 直播源加载 ----------------

    private fun startInitial() {
        val source = repo.currentSource()
        val initial = initialChannels(source)
        if (initial != null) {
            applyChannelsAndTune(initial, repo.lastChannelKey)
            refreshSource(source, allowFallback = false)
        } else {
            showStateLoading("正在加载频道列表…\n${source.name}")
            refreshSource(source, allowFallback = true)
        }
    }

    private fun initialChannels(source: ChannelRepository.Source): List<Channel>? {
        repo.loadCache(source.id)?.takeIf { it.isNotEmpty() }?.let { return it }
        if (source.id == "gitee_gx") return repo.loadSeedCache()?.takeIf { it.isNotEmpty() }
        return null
    }

    private fun selectSource(source: ChannelRepository.Source) {
        repo.currentSourceId = source.id
        sourceJob?.cancel()
        val cached = initialChannels(source)
        if (!cached.isNullOrEmpty()) {
            applyChannelsAndTune(cached, repo.lastChannelKey)
            refreshSource(source, allowFallback = false)
        } else {
            retryToken++
            player?.stop()
            player?.clearMediaItems()
            currentIndex = -1
            urlIndex = 0
            channels = emptyList()
            hideOsd()
            showStateLoading("正在加载频道列表…\n${source.name}")
            refreshSource(source, allowFallback = false)
        }
    }

    private fun nextBuiltIn(after: Source): Source? {
        val builtIns = repo.builtInSources()
        val idx = builtIns.indexOfFirst { it.id == after.id }
        return if (idx >= 0 && idx + 1 < builtIns.size) builtIns[idx + 1] else null
    }

    private fun refreshSource(source: Source, allowFallback: Boolean) {
        sourceJob?.cancel()
        sourceJob = lifecycleScope.launch {
            val list: List<Channel> = try {
                withContext(Dispatchers.IO) {
                    val text = repo.fetchSourceText(source)
                    val parsed = M3uParser.parse(text)
                    if (parsed.isEmpty()) throw IOException("未解析到可用频道，请确认是 M3U 直播源")
                    repo.saveCache(source.id, parsed)
                    parsed
                }
            } catch (e: CancellationException) {
                return@launch
            } catch (e: Exception) {
                if (repo.currentSourceId != source.id) return@launch
                onSourceFailed(source, e.message ?: "网络错误", allowFallback)
                return@launch
            }
            if (repo.currentSourceId != source.id) return@launch
            val playingKey = channels.getOrNull(currentIndex)?.key
            if (channels.isNotEmpty() && playingKey != null && list.any { it.key == playingKey }) {
                applyChannelsKeepPlaying(list)
            } else {
                applyChannelsAndTune(list, playingKey ?: repo.lastChannelKey)
            }
            showMessage("已更新「${source.name}」：${list.size} 个频道")
        }
    }

    private fun onSourceFailed(source: Source, reason: String, allowFallback: Boolean) {
        if (channels.isNotEmpty()) {
            showMessage("刷新失败：$reason，继续使用已缓存的频道")
            return
        }
        if (allowFallback) {
            val next = nextBuiltIn(source)
            if (next != null) {
                repo.currentSourceId = next.id
                showStateLoading("「${source.name}」加载失败\n正在尝试「${next.name}」…")
                refreshSource(next, allowFallback = true)
                return
            }
        }
        showStateError("无法加载频道列表", reason)
    }

    private fun applyChannelsAndTune(list: List<Channel>, preferredKey: String?) {
        if (panelMode == PanelMode.CHANNELS) closeChannelPanel()
        channels = list
        if (list.isEmpty()) {
            showStateError("暂无可用频道", "请按菜单键选择或更新直播源")
            return
        }
        val idx = preferredKey?.let { key -> list.indexOfFirst { it.key == key } }
            ?.takeIf { it >= 0 } ?: 0
        tuneTo(idx)
    }

    private fun applyChannelsKeepPlaying(list: List<Channel>) {
        val curKey = channels.getOrNull(currentIndex)?.key
        if (panelMode == PanelMode.CHANNELS) closeChannelPanel()
        channels = list
        val idx = if (curKey != null) list.indexOfFirst { it.key == curKey } else -1
        if (idx >= 0) {
            currentIndex = idx
            val ch = list[idx]
            binding.osdNumber.text = "%03d".format(ch.number)
            binding.osdName.text = ch.name
            binding.osdMeta.text = "${ch.group} · $currentStatusMeta"
        } else {
            tuneTo(0)
        }
    }

    // ---------------- 换台与播放状态 ----------------

    private fun tuneTo(index: Int, showOsd: Boolean = true) {
        if (channels.isEmpty()) return
        val i = ((index % channels.size) + channels.size) % channels.size
        currentIndex = i
        urlIndex = 0
        retryCount = 0
        hasRenderedCurrent = false
        repo.lastChannelKey = channels[i].key
        startCurrentUrl()
        if (showOsd) showChannelOsd()
    }

    private fun startCurrentUrl() {
        val p = player ?: return
        val ch = channels.getOrNull(currentIndex) ?: return
        val url = ch.urls.getOrNull(urlIndex) ?: return
        retryToken++
        hasRenderedCurrent = false
        currentStatusMeta = "正在连接…"
        showStateConnecting(ch)
        updateStatusMeta("正在连接…")
        p.setMediaItem(MediaItem.fromUri(url))
        p.prepare()
        p.playWhenReady = isForeground
    }

    private fun handleBuffering() {
        if (currentIndex < 0) return
        if (!hasRenderedCurrent) {
            val ch = channels.getOrNull(currentIndex) ?: return
            showStateConnecting(ch)
            updateStatusMeta("正在连接…")
        } else {
            updateStatusMeta("缓冲中…")
        }
    }

    private fun handleReady() {
        hasRenderedCurrent = true
        retryCount = 0
        hideStateOverlay()
        currentStatusMeta = "正在播放"
        if (binding.channelOsd.visibility == View.VISIBLE) {
            updateStatusMeta("正在播放")
            scheduleOsdHide(3500)
        }
    }

    private fun handleStreamFailure(reason: String) {
        val ch = channels.getOrNull(currentIndex) ?: return
        if (player == null) return
        if (urlIndex + 1 < ch.urls.size) {
            urlIndex++
            startCurrentUrl()
            return
        }
        val tried = if (ch.urls.size > 1) "已尝试 ${ch.urls.size} 条线路 · " else ""
        if (retryCount < MAX_AUTO_RETRIES) {
            retryCount++
            val left = MAX_AUTO_RETRIES - retryCount + 1
            showStateNoSignal("$tried$reason", "3 秒后自动重试（还有 $left 次） · 上下键换台")
            val token = ++retryToken
            mainHandler.postDelayed({
                if (token == retryToken && !isFinishing && !isDestroyed) {
                    urlIndex = 0
                    startCurrentUrl()
                }
            }, 3_000)
        } else {
            showStateNoSignal("$tried$reason", "上下键换台 · OK 打开频道列表 · 菜单键更换直播源")
        }
    }

    private fun nextChannel(step: Int) {
        if (channels.isEmpty()) return
        tuneTo(if (currentIndex < 0) 0 else currentIndex + step)
    }

    // ---------------- 状态覆盖层 / OSD ----------------

    private fun showStateConnecting(ch: Channel) {
        binding.stateOverlay.visibility = View.VISIBLE
        binding.stateProgress.visibility = View.VISIBLE
        binding.stateTitle.text = "正在连接"
        val sub = StringBuilder()
        sub.append("%03d".format(ch.number)).append("  ").append(ch.name)
        if (ch.urls.size > 1) {
            sub.append("\n线路 ").append(urlIndex + 1).append(" / ").append(ch.urls.size)
        }
        binding.stateSub.text = sub.toString()
        binding.stateHint.text = "请稍候…"
    }

    private fun showStateLoading(text: String) {
        binding.stateOverlay.visibility = View.VISIBLE
        binding.stateProgress.visibility = View.VISIBLE
        binding.stateTitle.text = "正在加载"
        binding.stateSub.text = text
        binding.stateHint.text = "请稍候…"
    }

    private fun showStateNoSignal(reasonLine: String, hintLine: String) {
        updateStatusMeta("无信号")
        binding.stateOverlay.visibility = View.VISIBLE
        binding.stateProgress.visibility = View.GONE
        binding.stateTitle.text = "无信号"
        binding.stateSub.text = reasonLine
        binding.stateHint.text = hintLine
    }

    private fun showStateError(title: String, message: String) {
        binding.stateOverlay.visibility = View.VISIBLE
        binding.stateProgress.visibility = View.GONE
        binding.stateTitle.text = title
        binding.stateSub.text = message
        binding.stateHint.text = "按 OK 重试 · 按菜单键选择直播源"
    }

    private fun hideStateOverlay() {
        binding.stateOverlay.visibility = View.GONE
    }

    private fun showChannelOsd() {
        val ch = channels.getOrNull(currentIndex) ?: return
        binding.channelOsd.visibility = View.VISIBLE
        binding.osdNumber.text = "%03d".format(ch.number)
        binding.osdName.text = ch.name
        binding.osdMeta.text = "${ch.group} · $currentStatusMeta"
        showClock()
        scheduleOsdHide(4000)
    }

    private fun showInfoOsd() {
        val ch = channels.getOrNull(currentIndex) ?: return
        hideNumberOsd()
        val line = "线路 ${urlIndex + 1}/${ch.urls.size}"
        binding.channelOsd.visibility = View.VISIBLE
        binding.osdNumber.text = "%03d".format(ch.number)
        binding.osdName.text = ch.name
        binding.osdMeta.text = "${ch.group} · $currentStatusMeta · $line\n${hostOf(ch.urls.getOrNull(urlIndex))}"
        showClock()
        scheduleOsdHide(6000)
    }

    private fun hostOf(url: String?): String {
        if (url == null) return ""
        return try {
            URL(url).host ?: url
        } catch (e: Exception) {
            url
        }
    }

    private fun updateStatusMeta(meta: String) {
        currentStatusMeta = meta
        if (binding.channelOsd.visibility == View.VISIBLE) {
            val ch = channels.getOrNull(currentIndex) ?: return
            binding.osdMeta.text = "${ch.group} · $meta"
        }
    }

    private fun scheduleOsdHide(delayMs: Long) {
        val token = ++osdHideToken
        mainHandler.postDelayed({
            if (token == osdHideToken) hideOsd()
        }, delayMs)
    }

    private fun hideOsd() {
        osdHideToken++
        binding.channelOsd.visibility = View.GONE
        binding.clockOsd.visibility = View.GONE
    }

    private fun showClock() {
        val now = Date()
        binding.clockTime.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        binding.clockDate.text = SimpleDateFormat("M月d日 E", Locale.CHINA).format(now)
        binding.clockOsd.visibility = View.VISIBLE
    }

    private fun showMessage(text: String) {
        binding.messageOsd.text = text
        binding.messageOsd.visibility = View.VISIBLE
        val token = ++messageHideToken
        mainHandler.postDelayed({
            if (token == messageHideToken) binding.messageOsd.visibility = View.GONE
        }, 2800)
    }

    private fun hideMessage() {
        messageHideToken++
        binding.messageOsd.visibility = View.GONE
    }

    // ---------------- 音量 ----------------

    private fun adjustVolume(delta: Int) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val target = (cur + delta).coerceIn(0, max)
            if (target != cur) am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            val muted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.isStreamMute(AudioManager.STREAM_MUSIC)
            } else {
                false
            }
            showVolumeOsd(if (muted) 0 else target * 100 / max, muted)
        } catch (_: Exception) {
        }
    }

    private fun toggleMute() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val wasMuted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.isStreamMute(AudioManager.STREAM_MUSIC)
            } else {
                false
            }
            am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (wasMuted) AudioManager.ADJUST_UNMUTE else AudioManager.ADJUST_MUTE,
                0
            )
            val nowMuted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.isStreamMute(AudioManager.STREAM_MUSIC)
            } else {
                !wasMuted
            }
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            showVolumeOsd(if (nowMuted) 0 else cur * 100 / max, nowMuted)
        } catch (_: Exception) {
        }
    }

    private fun showVolumeOsd(percent: Int, muted: Boolean) {
        binding.volumeOsd.visibility = View.VISIBLE
        binding.volumeBar.progress = percent.coerceIn(0, 100)
        binding.volumeText.text = if (muted) "静音" else percent.toString()
        val token = ++volumeHideToken
        mainHandler.postDelayed({
            if (token == volumeHideToken) binding.volumeOsd.visibility = View.GONE
        }, 1800)
    }

    private fun hideVolumeOsd() {
        volumeHideToken++
        binding.volumeOsd.visibility = View.GONE
    }

    // ---------------- 数字键选台 ----------------

    private fun onDigit(digit: Int) {
        if (channels.isEmpty()) return
        hideOsd()
        numberToken++
        numberBuffer += digit.toString()
        if (numberBuffer.length > 3) numberBuffer = numberBuffer.takeLast(3)
        val value = numberBuffer.toInt()
        if (value > channels.size) {
            val bad = numberBuffer
            numberBuffer = ""
            hideNumberOsd()
            showMessage("频道 $bad 不存在（共 ${channels.size} 个频道）")
            return
        }
        binding.numberInput.text = numberBuffer
        binding.numberOsd.visibility = View.VISIBLE
        val token = numberToken
        mainHandler.postDelayed({
            if (token == numberToken) commitNumberInput()
        }, 1500)
    }

    private fun commitNumberInput() {
        val n = numberBuffer.toIntOrNull() ?: return
        numberBuffer = ""
        hideNumberOsd()
        if (n in 1..channels.size) {
            tuneTo(n - 1)
        } else {
            showMessage("频道 $n 不存在")
        }
    }

    private fun hideNumberOsd() {
        numberToken++
        binding.numberOsd.visibility = View.GONE
    }

    // ---------------- 频道列表 ----------------

    private fun setupChannelPanel() {
        adapter = ChannelListAdapter { ch ->
            closeChannelPanel()
            tuneTo(ch.number - 1)
        }
        binding.channelRecycler.layoutManager = LinearLayoutManager(this)
        binding.channelRecycler.adapter = adapter
        binding.channelRecycler.itemAnimator = null
        binding.tabCctv.setOnClickListener { if (panelMode == PanelMode.CHANNELS) switchGroupTo(M3uParser.GROUP_CCTV) }
        binding.tabSat.setOnClickListener { if (panelMode == PanelMode.CHANNELS) switchGroupTo(M3uParser.GROUP_SAT) }
    }

    private fun openChannelPanel() {
        if (channels.isEmpty()) {
            retryLoading()
            return
        }
        panelMode = PanelMode.CHANNELS
        hideOsd()
        hideVolumeOsd()
        hideNumberOsd()
        hideMessage()
        binding.dimLayer.visibility = View.VISIBLE
        binding.settingsPanel.visibility = View.GONE
        binding.channelPanel.visibility = View.VISIBLE
        val cur = channels.getOrNull(currentIndex)
        val group = cur?.group
            ?: M3uParser.GROUP_ORDER.firstOrNull { g -> channels.any { it.group == g } }
            ?: M3uParser.GROUP_CCTV
        showGroup(group)
    }

    private fun closeChannelPanel() {
        if (panelMode != PanelMode.CHANNELS) return
        panelMode = PanelMode.NONE
        binding.channelPanel.visibility = View.GONE
        binding.dimLayer.visibility = View.GONE
        binding.root.requestFocus()
    }

    private fun showGroup(group: String) {
        activeGroup = group
        val items = channels.filter { it.group == group }
        adapter.playingNumber = channels.getOrNull(currentIndex)?.number ?: -1
        adapter.setItems(items)
        updateTabs()
        binding.panelCount.text = "${group} · ${items.size} 个频道"
        if (items.isEmpty()) return
        val curIdx = items.indexOfFirst { it.number == adapter.playingNumber }.let { if (it >= 0) it else 0 }
        focusRecyclerItem(curIdx)
    }

    private fun focusRecyclerItem(position: Int, attempt: Int = 0) {
        val rv = binding.channelRecycler
        mainHandler.postDelayed({
            if (panelMode != PanelMode.CHANNELS) return@postDelayed
            val lm = rv.layoutManager as? LinearLayoutManager
            if (attempt == 0 && lm != null) {
                lm.scrollToPositionWithOffset(position, 0)
            }
            val vh = rv.findViewHolderForAdapterPosition(position)
            if (vh != null && vh.itemView.requestFocus()) return@postDelayed
            if (attempt < 12) {
                focusRecyclerItem(position, attempt + 1)
            } else {
                rv.requestFocus()
            }
        }, if (attempt == 0) 0 else 40)
    }

    private fun switchGroup(step: Int) {
        val available = M3uParser.GROUP_ORDER.filter { g -> channels.any { it.group == g } }
        if (available.isEmpty()) return
        val cur = available.indexOf(activeGroup).let { if (it < 0) 0 else it }
        val next = available[((cur + step) % available.size + available.size) % available.size]
        if (next != activeGroup) showGroup(next)
    }

    private fun switchGroupTo(group: String) {
        if (channels.any { it.group == group } && group != activeGroup) showGroup(group)
    }

    private fun updateTabs() {
        val tabs = listOf(
            M3uParser.GROUP_CCTV to binding.tabCctv,
            M3uParser.GROUP_SAT to binding.tabSat
        )
        for ((g, tv) in tabs) {
            val active = g == activeGroup
            tv.setBackgroundResource(if (active) R.drawable.bg_tab_active else R.drawable.bg_tab_inactive)
            tv.setTextColor(if (active) 0xFF1A1200.toInt() else 0xFFB0B6C0.toInt())
        }
    }

    // ---------------- 设置面板 ----------------

    private fun renderSettings() {
        val container = binding.settingsRows
        container.removeAllViews()
        val cur = repo.currentSource()
        binding.settingsCurrent.text = "当前：${cur.name} · ${channels.size} 个频道"

        addSection("直播源（OK 切换并刷新）")
        for (s in repo.allSources()) {
            val sub = if (s.url.startsWith("content://")) "本地文件" else s.url
            val badge = if (s.id == cur.id) "使用中" else null
            addSettingRow(s.name, sub, badge) {
                closeSettings()
                selectSource(s)
            }
        }
        addSettingRow("添加自定义直播源…", "输入 M3U / M3U8 直播源地址", null) { showAddSourceDialog() }
        addSettingRow("导入本地 M3U 文件…", "从电视本地存储选择 m3u / m3u8 文件", null) { pickLocalFile() }
        addSettingRow("重新加载当前直播源", cur.name, null) {
            closeSettings()
            showMessage("正在刷新频道列表…")
            refreshSource(repo.currentSource(), allowFallback = false)
        }
        val customs = repo.customSources()
        if (customs.isNotEmpty()) {
            addSettingRow("删除自定义直播源…", "共 ${customs.size} 个自定义源", null) { showDeleteSourceDialog() }
        }

        addSection("遥控器操作说明")
        addHelp("上 / 下键：切换上一个 / 下一个频道")
        addHelp("左 / 右键：调节音量（静音键可静音）")
        addHelp("数字键：直接输入频道号，稍候自动切换")
        addHelp("OK 键：打开频道列表（列表内左右键切换分组）")
        addHelp("菜单键：打开本设置页面")
        addHelp("信息键：显示当前频道与线路信息")

        addSection("关于")
        addHelp("模拟电视  v$versionName")
        addHelp("频道来自公开网络直播源，如失效请在“直播源”中刷新或更换")
    }

    private fun addSection(title: String) {
        val tv = TextView(this)
        tv.text = title
        tv.textSize = 14f
        tv.setTextColor(0xFF8A93A0.toInt())
        tv.setPadding(dp(6), dp(16), 0, dp(6))
        binding.settingsRows.addView(tv)
    }

    private fun addHelp(text: String) {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 14f
        tv.setTextColor(0xFFC3C9D2.toInt())
        tv.setPadding(dp(6), dp(4), dp(6), dp(4))
        binding.settingsRows.addView(tv)
    }

    private fun addSettingRow(title: String, subtitle: String, badge: String?, onClick: () -> Unit) {
        val row = RowSettingBinding.inflate(layoutInflater, binding.settingsRows, false)
        row.rowTitle.text = title
        row.rowSub.text = subtitle
        if (badge != null) {
            row.rowBadge.text = badge
            row.rowBadge.visibility = View.VISIBLE
        } else {
            row.rowBadge.visibility = View.GONE
        }
        row.root.setOnClickListener { onClick() }
        binding.settingsRows.addView(row.root)
    }

    private fun openSettings() {
        panelMode = PanelMode.SETTINGS
        hideOsd()
        hideVolumeOsd()
        hideNumberOsd()
        hideMessage()
        renderSettings()
        binding.dimLayer.visibility = View.VISIBLE
        binding.channelPanel.visibility = View.GONE
        binding.settingsPanel.visibility = View.VISIBLE
        focusSettingRow(1)
    }

    private fun closeSettings() {
        if (panelMode != PanelMode.SETTINGS) return
        panelMode = PanelMode.NONE
        binding.settingsPanel.visibility = View.GONE
        binding.dimLayer.visibility = View.GONE
        binding.root.requestFocus()
    }

    private fun focusSettingRow(index: Int, attempt: Int = 0) {
        mainHandler.postDelayed({
            if (panelMode != PanelMode.SETTINGS) return@postDelayed
            val container = binding.settingsRows
            var target: View? = container.getChildAt(index)?.takeIf { it.isFocusable }
            if (target == null) {
                for (i in 0 until container.childCount) {
                    val c = container.getChildAt(i)
                    if (c.isFocusable) {
                        target = c
                        break
                    }
                }
            }
            if (target != null && target.requestFocus()) return@postDelayed
            if (attempt < 8) focusSettingRow(index, attempt + 1)
        }, if (attempt == 0) 0 else 40)
    }

    private fun showAddSourceDialog() {
        val input = EditText(this).apply {
            hint = "https://example.com/tv.m3u"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF8A93A0.toInt())
        }
        val container = FrameLayout(this).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(
                input,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("添加自定义直播源")
            .setView(container)
            .setPositiveButton("确定", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val url = input.text.toString().trim()
                if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
                    input.error = "地址需以 http:// 或 https:// 开头"
                    return@setOnClickListener
                }
                val host = runCatching { URL(url).host }.getOrNull()
                if (host.isNullOrBlank()) {
                    input.error = "地址格式不正确"
                    return@setOnClickListener
                }
                dialog.dismiss()
                val source = repo.addCustomSource(host, url)
                closeSettings()
                selectSource(source)
            }
        }
        dialog.setOnDismissListener {
            if (panelMode == PanelMode.SETTINGS) focusSettingRow(1)
        }
        dialog.show()
    }

    private fun showDeleteSourceDialog() {
        val customs = repo.customSources()
        if (customs.isEmpty()) return
        val names = customs.map { it.name }.toTypedArray()
        val dialog = AlertDialog.Builder(this)
            .setTitle("删除自定义直播源")
            .setItems(names) { _, which ->
                val s = customs[which]
                repo.removeCustomSource(s.id)
                if (repo.currentSourceId == s.id) {
                    val fallback = repo.builtInSources().first()
                    closeSettings()
                    selectSource(fallback)
                } else {
                    renderSettings()
                    focusSettingRow(1)
                    showMessage("已删除「${s.name}」")
                }
            }
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnDismissListener {
            if (panelMode == PanelMode.SETTINGS) focusSettingRow(1)
        }
        dialog.show()
    }

    private fun pickLocalFile() {
        try {
            openDocLauncher.launch(arrayOf("*/*"))
        } catch (e: Exception) {
            showMessage("无法打开文件选择器")
        }
    }

    private fun importLocalFile(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }
        var displayName = uri.lastPathSegment ?: "本地文件"
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) displayName = c.getString(0) ?: displayName
            }
        } catch (_: Exception) {
        }
        val source = repo.addCustomSource("本地文件 · $displayName", uri.toString())
        closeSettings()
        selectSource(source)
    }

    // ---------------- 按键分发 ----------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_UP && handledKeys.remove(code)) return true
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)

        // 音量键在任何界面下都由本应用处理
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                handledKeys.add(code)
                adjustVolume(+1)
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                handledKeys.add(code)
                adjustVolume(-1)
                return true
            }
            KeyEvent.KEYCODE_VOLUME_MUTE -> {
                handledKeys.add(code)
                toggleMute()
                return true
            }
        }

        when (panelMode) {
            PanelMode.CHANNELS -> when (code) {
                KeyEvent.KEYCODE_BACK -> {
                    handledKeys.add(code)
                    closeChannelPanel()
                    return true
                }
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> {
                    handledKeys.add(code)
                    openSettings()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_UP -> {
                    handledKeys.add(code)
                    switchGroup(-1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_DOWN -> {
                    handledKeys.add(code)
                    switchGroup(+1)
                    return true
                }
            }
            PanelMode.SETTINGS -> when (code) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> {
                    handledKeys.add(code)
                    closeSettings()
                    return true
                }
            }
            PanelMode.NONE -> when (code) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_UP -> {
                    handledKeys.add(code)
                    nextChannel(-1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_DOWN -> {
                    handledKeys.add(code)
                    nextChannel(+1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    handledKeys.add(code)
                    adjustVolume(-1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    handledKeys.add(code)
                    adjustVolume(+1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    handledKeys.add(code)
                    openChannelPanel()
                    return true
                }
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> {
                    handledKeys.add(code)
                    openSettings()
                    return true
                }
                KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_GUIDE -> {
                    handledKeys.add(code)
                    showInfoOsd()
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    handledKeys.add(code)
                    if (event.repeatCount == 0) finish()
                    return true
                }
                else -> {
                    val digit = digitForKey(code)
                    if (digit != null) {
                        handledKeys.add(code)
                        onDigit(digit)
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun digitForKey(code: Int): Int? = when (code) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
        else -> null
    }

    private fun retryLoading() {
        val src = repo.currentSource()
        showStateLoading("正在重试加载…\n${src.name}")
        refreshSource(src, allowFallback = true)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val MAX_AUTO_RETRIES = 3
    }
}
