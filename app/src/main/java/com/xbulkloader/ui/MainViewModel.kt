package com.xbulkloader.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xbulkloader.XBulkLoaderApp
import com.xbulkloader.core.LinkParser
import com.xbulkloader.core.MediaSelection
import com.xbulkloader.core.ScanNotice
import com.xbulkloader.data.db.RunEntity
import com.xbulkloader.data.db.RunItemEntity
import com.xbulkloader.data.download.DownloadService
import com.xbulkloader.data.scan.ChunkAssembler
import com.xbulkloader.data.scan.ScanSession
import com.xbulkloader.data.session.XSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app: Application = application
    private val container = (application as XBulkLoaderApp).container
    private val repository = container.repository

    private val _ui = MutableStateFlow(
        UiState(
            screen = Screen.Start,
            loggedIn = runCatching { XSession.isLoggedIn() }.getOrDefault(false),
        ),
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val currentRunId = MutableStateFlow<Long?>(null)

    val currentRun: StateFlow<RunEntity?> = currentRunId
        .flatMapLatest { id -> if (id == null) flowOf(null) else repository.observeRun(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val currentItems: StateFlow<List<RunItemEntity>> = currentRunId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeItems(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val latestInterrupted: StateFlow<RunEntity?> = repository.observeLatestInterrupted()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private sealed interface ScanEvent {
        data class Start(val runId: Long, val handle: String, val selection: MediaSelection) : ScanEvent
        data class Bridge(val raw: String) : ScanEvent
        data object ScrollSettled : ScanEvent
        data object RetryReload : ScanEvent
        data object Stop : ScanEvent
        data class PageNotice(val notice: ScanNotice) : ScanEvent
        data object PageError : ScanEvent
    }

    private val scanEvents = Channel<ScanEvent>(Channel.UNLIMITED)
    private val scanScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val assembler = ChunkAssembler()

    // Only touched by the scan actor (single-threaded dispatcher).
    private var scanSession: ScanSession? = null
    private var scanRunId: Long? = null
    private var scanHandle: String = ""
    private var scanSelection: MediaSelection = MediaSelection.BOTH
    private var scanContentVersion: Long = 0L
    private var scanLastSeenVersion: Long = 0L
    private var userMediaResponses: Int = 0
    private var scanFinished: Boolean = false

    init {
        _ui.update { it.copy(screen = if (it.loggedIn) Screen.Start else Screen.Login) }

        viewModelScope.launch {
            currentRun.collect { run ->
                if (run == null) return@collect
                if (_ui.value.screen is Screen.Progress &&
                    run.id == currentRunId.value &&
                    run.status.isTerminal
                ) {
                    scanEvents.trySend(ScanEvent.Stop)
                    _ui.update {
                        it.copy(
                            screen = Screen.Finished(run.id),
                            scanNotice = null,
                            showXPage = false,
                            scanDone = true,
                        )
                    }
                }
            }
        }

        scanScope.launch {
            for (event in scanEvents) {
                try {
                    handleScanEvent(event)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    Log.w(TAG, "Scan event failed", t)
                }
            }
        }
    }

    // ---- User actions -------------------------------------------------------

    fun onLinkInputChange(value: String) {
        _ui.update { it.copy(linkInput = value, linkError = null) }
    }

    fun submitLink() {
        val parsed = LinkParser.parseAccountLink(_ui.value.linkInput)
        if (parsed == null) {
            _ui.update {
                it.copy(linkError = "Bitte einen gültigen X-Kontolink oder @Namen eingeben.")
            }
        } else {
            _ui.update { it.copy(linkError = null, screen = Screen.Mode(parsed)) }
        }
    }

    fun goToStart() {
        scanEvents.trySend(ScanEvent.Stop)
        currentRunId.value = null
        _ui.update {
            it.copy(
                screen = Screen.Start,
                scanNotice = null,
                showXPage = false,
                scanDone = false,
                reloadToken = 0,
                linkError = null,
                busyStarting = false,
            )
        }
    }

    fun startRun(handle: String, selection: MediaSelection) {
        if (_ui.value.busyStarting) return
        _ui.update { it.copy(busyStarting = true, linkError = null) }
        viewModelScope.launch {
            try {
                val cleanHandle = handle.trim().removePrefix("@")
                val runId = repository.createRun(cleanHandle, selection)
                scanEvents.trySend(ScanEvent.Start(runId, cleanHandle, selection))
                currentRunId.value = runId
                _ui.update {
                    it.copy(
                        screen = Screen.Progress(runId, cleanHandle),
                        busyStarting = false,
                        scanNotice = null,
                        showXPage = false,
                        scanDone = false,
                        reloadToken = 0,
                    )
                }
                try {
                    DownloadService.start(app, runId, cleanHandle)
                } catch (_: Throwable) {
                    runCatching {
                        repository.failRun(
                            runId,
                            ScanNotice.NETWORK.name,
                            "Downloaddienst konnte nicht gestartet werden.",
                        )
                    }
                }
            } catch (_: Throwable) {
                _ui.update {
                    it.copy(
                        busyStarting = false,
                        linkError = "Lauf konnte nicht gestartet werden.",
                    )
                }
            }
        }
    }

    fun retryRun(run: RunEntity) {
        startRun(run.displayHandle, run.selection)
    }

    fun resumeInterrupted(run: RunEntity) {
        startRun(run.displayHandle, run.selection)
    }

    fun dismissInterrupted(runId: Long) {
        viewModelScope.launch { runCatching { repository.cancelRun(runId) } }
    }

    fun cancelActiveRun() {
        val runId = (_ui.value.screen as? Screen.Progress)?.runId ?: return
        scanEvents.trySend(ScanEvent.Stop)
        viewModelScope.launch {
            runCatching { repository.cancelRun(runId) }
            DownloadService.cancel(app, runId)
        }
    }

    fun openXPage() {
        val state = _ui.value
        if (state.screen is Screen.Progress && !state.scanDone && state.scanNotice == null) {
            _ui.update { it.copy(showXPage = true) }
        }
    }

    /** Leaves the X overlay (or a rate-limit/network notice) and restarts scanning from the media page. */
    fun resumeScanAfterOverlay() {
        if (_ui.value.screen !is Screen.Progress) return
        scanEvents.trySend(ScanEvent.RetryReload)
        _ui.update {
            it.copy(
                scanNotice = null,
                showXPage = false,
                scanDone = false,
                reloadToken = it.reloadToken + 1,
            )
        }
    }

    fun onBridgeMessage(raw: String) {
        if (_ui.value.screen is Screen.Progress) {
            scanEvents.trySend(ScanEvent.Bridge(raw))
        }
    }

    fun onScanScrollSettled() {
        if (_ui.value.screen is Screen.Progress) {
            scanEvents.trySend(ScanEvent.ScrollSettled)
        }
    }

    fun onScanPageFinished(url: String) {
        if (_ui.value.screen !is Screen.Progress) return
        val lower = url.lowercase(Locale.ROOT)
        val isXHost = lower.startsWith("https://x.com") || lower.startsWith("https://twitter.com") ||
            lower.startsWith("https://www.x.com") || lower.startsWith("https://mobile.x.com") ||
            lower.startsWith("https://mobile.twitter.com")
        val notice = when {
            "/i/flow/login" in lower ||
                (isXHost && (lower.substringAfter("://").substringAfter('/', "").startsWith("login"))) ->
                ScanNotice.LOGIN_REQUIRED
            "/account/access" in lower || "login_challenge" in lower || "/i/flow/consent" in lower ->
                ScanNotice.CONFIRMATION_REQUIRED
            else -> null
        }
        if (notice != null) scanEvents.trySend(ScanEvent.PageNotice(notice))
    }

    fun onScanPageError() {
        if (_ui.value.screen is Screen.Progress) {
            scanEvents.trySend(ScanEvent.PageError)
        }
    }

    fun checkLoginCookie() {
        if (_ui.value.screen != Screen.Login) return
        val loggedIn = runCatching { XSession.isLoggedIn() }.getOrDefault(false)
        if (loggedIn) {
            _ui.update { it.copy(loggedIn = true, screen = Screen.Start) }
        }
    }

    fun logout() {
        scanEvents.trySend(ScanEvent.Stop)
        viewModelScope.launch {
            runCatching { XSession.clearAll() }
            currentRunId.value = null
            _ui.value = UiState(screen = Screen.Login, loggedIn = false)
        }
    }

    override fun onCleared() {
        scanEvents.close()
        scanScope.cancel()
        super.onCleared()
    }

    // ---- Scan actor ---------------------------------------------------------

    private suspend fun handleScanEvent(event: ScanEvent) {
        when (event) {
            is ScanEvent.Start -> {
                assembler.clear()
                scanRunId = event.runId
                scanHandle = event.handle.removePrefix("@")
                scanSelection = event.selection
                scanSession = ScanSession(scanHandle, event.selection)
                scanContentVersion = 0L
                scanLastSeenVersion = 0L
                userMediaResponses = 0
                scanFinished = false
            }

            is ScanEvent.Bridge -> handleBridgeMessage(event.raw)
            ScanEvent.ScrollSettled -> handleScrollSettled()
            ScanEvent.RetryReload -> restartScanSession()
            ScanEvent.Stop -> stopScan()
            is ScanEvent.PageNotice -> {
                if (!scanFinished && scanRunId != null && _ui.value.screen is Screen.Progress &&
                    _ui.value.scanNotice == null
                ) {
                    _ui.update { it.copy(scanNotice = event.notice, showXPage = true) }
                }
            }

            ScanEvent.PageError -> {
                if (!scanFinished && scanRunId != null && _ui.value.screen is Screen.Progress &&
                    _ui.value.scanNotice == null
                ) {
                    _ui.update { it.copy(scanNotice = ScanNotice.NETWORK, showXPage = false) }
                }
            }
        }
    }

    private suspend fun handleBridgeMessage(raw: String) {
        if (scanFinished || scanRunId == null || scanSession == null) return
        if (_ui.value.scanNotice != null) return
        val done = assembler.accept(raw) ?: return
        val runId = scanRunId ?: return
        val session = scanSession ?: return
        val operation = ScanSession.operationOf(done.url) ?: return

        val update = session.onGraphqlResponse(done.url, done.status, done.body)
        if (operation == "UserMedia") userMediaResponses += 1
        update.account?.let { account -> repository.updateAccount(runId, account) }
        if (update.newItems.isNotEmpty()) {
            repository.addScannedItems(runId, update.newItems)
        }
        if (update.hasNewContent) {
            scanContentVersion += 1
        }
        update.notice?.let { notice -> handleNotice(runId, notice) }
    }

    private suspend fun handleNotice(runId: Long, notice: ScanNotice) {
        when (notice) {
            ScanNotice.ACCOUNT_UNAVAILABLE -> {
                scanFinished = true
                _ui.update { it.copy(scanNotice = notice, showXPage = false) }
                repository.failRun(
                    runId,
                    notice.name,
                    "Konto nicht verfügbar, gelöscht oder gesperrt.",
                )
            }

            ScanNotice.LOGIN_REQUIRED,
            ScanNotice.CONFIRMATION_REQUIRED,
            ScanNotice.PAGE_UNRECOGNIZED -> _ui.update { it.copy(scanNotice = notice, showXPage = true) }

            ScanNotice.RATE_LIMITED,
            ScanNotice.NETWORK -> _ui.update { it.copy(scanNotice = notice, showXPage = false) }
        }
    }

    private suspend fun handleScrollSettled() {
        if (scanFinished || scanRunId == null) return
        val state = _ui.value
        if (state.scanNotice != null || state.showXPage || state.scanDone) return
        val session = scanSession ?: return

        if (scanContentVersion != scanLastSeenVersion) {
            scanLastSeenVersion = scanContentVersion
            return
        }
        if (!session.onIdleScroll()) return

        if (userMediaResponses == 0) {
            _ui.update { it.copy(scanNotice = ScanNotice.PAGE_UNRECOGNIZED, showXPage = true) }
        } else {
            finishScan()
        }
    }

    private suspend fun finishScan() {
        if (scanFinished) return
        scanFinished = true
        _ui.update { it.copy(scanDone = true) }
        val runId = scanRunId
        if (runId != null) {
            runCatching { repository.markScanDone(runId) }
        }
    }

    private fun restartScanSession() {
        if (scanRunId == null) return
        scanSession = ScanSession(scanHandle, scanSelection)
        scanFinished = false
        userMediaResponses = 0
        scanLastSeenVersion = scanContentVersion
        assembler.clear()
        _ui.update { it.copy(scanNotice = null, showXPage = false, scanDone = false) }
    }

    private fun stopScan() {
        scanRunId = null
        scanSession = null
        scanFinished = true
        assembler.clear()
    }

    companion object {
        private const val TAG = "XBulkLoader"
    }
}
