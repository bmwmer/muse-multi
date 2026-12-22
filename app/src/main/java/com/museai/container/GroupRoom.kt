package com.museai.container

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.museai.container.ui.MuseAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

internal data class RoomMember(
    val account: MuseAccount,
    val mention: String,
    val hasSavedCookie: Boolean
)

internal data class PendingGroupAttachment(
    val id: String,
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long
)

internal class GroupRoom(
    private val scope: CoroutineScope,
    private val spaceClient: CloudflareSpaceClient,
    private val webBridge: SpaceWebViewBridge? = null,
    private val onAccountTurnFinished: (String) -> Unit = {}
) {
    var config by mutableStateOf(spaceClient.loadConfig())
        private set
    var members by mutableStateOf<List<RoomMember>>(emptyList())
        private set
    var messages by mutableStateOf<List<SpaceMessage>>(emptyList())
        private set
    var draft by mutableStateOf("")
    var selectedIds by mutableStateOf<Set<String>>(emptySet())
    var pendingAttachments by mutableStateOf<List<PendingGroupAttachment>>(emptyList())
        private set
    var replyingTo by mutableStateOf<SpaceMessage?>(null)
        private set

    var isTestingConnection by mutableStateOf(false)
        private set
    var connectionStatus by mutableStateOf<String?>(null)
        private set
    var isConnected by mutableStateOf(false)
        private set
    var isLoadingMessages by mutableStateOf(false)
        private set
    var isSending by mutableStateOf(false)
        private set
    var isTranscribingVoice by mutableStateOf(false)
        private set
    var dispatchStatus by mutableStateOf<String?>(null)
        private set
    var activeDispatchAccountIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    private var pollingJob: Job? = null
    private val activeDispatchJobs = CopyOnWriteArrayList<Job>()
    private val accountMutexes = ConcurrentHashMap<String, Mutex>()
    /** Satu siklus fetch+commit pesan pada satu waktu (cegah saling timpa). */
    private val fetchMutex = Mutex()
    private val activeTurnCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val statusByAccount = ConcurrentHashMap<String, String>()
    private val suppressUnreadUntilMs = ConcurrentHashMap<String, Long>()
    private var lastMessageId: Long = 0L

    fun isDispatchingAccount(accountId: String): Boolean = accountId in activeDispatchAccountIds

    fun markUnreadSuppressed(accountId: String, durationMs: Long = 5_000L) {
        val targetUntil = SystemClock.elapsedRealtime() + durationMs
        suppressUnreadUntilMs.compute(accountId) { _, existing ->
            if (existing != null && existing > targetUntil) existing else targetUntil
        }
    }

    fun shouldSuppressUnread(accountId: String): Boolean {
        if (accountId in activeDispatchAccountIds) return true
        val until = suppressUnreadUntilMs[accountId] ?: return false
        if (SystemClock.elapsedRealtime() <= until) return true
        suppressUnreadUntilMs.remove(accountId, until)
        return false
    }

    fun syncAccounts(accounts: List<MuseAccount>, cookieAccountIds: Set<String>) {
        val roster = buildRoomMembers(accounts, cookieAccountIds)
        members = roster
        val validIds = roster.map { it.account.id }.toSet()
        selectedIds = selectedIds.intersect(validIds)
    }

    fun updateConfig(newConfig: SpaceConfig, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        cancelDispatch()
        // Status koneksi lama tidak berlaku untuk konfigurasi baru.
        isConnected = false
        val saved = spaceClient.saveConfig(newConfig)
        config = saved
        spaceRooms = spaceClient.listRooms()
        messages = emptyList()
        lastMessageId = 0L
        errorMessage = null
        if (!saved.isConfigured) {
            isConnected = false
            connectionStatus = "URL Cloudflare Worker belum diisi"
            onResult(false, connectionStatus!!)
            return
        }
        isTestingConnection = true
        connectionStatus = "Menguji koneksi Space..."
        scope.launch {
            val res = spaceClient.testHealth(saved)
            isTestingConnection = false
            res.onSuccess { okMsg ->
                isConnected = true
                connectionStatus = okMsg
                refreshNow()
                onResult(true, okMsg)
            }.onFailure { err ->
                isConnected = false
                val msg = err.localizedMessage ?: "Gagal terhubung ke Cloudflare Space"
                connectionStatus = msg
                onResult(false, msg)
            }
        }
    }

    fun reconnectSpace(onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        if (isTestingConnection) {
            onResult(false, connectionStatus ?: "Menguji koneksi Space...")
            return
        }
        val saved = spaceClient.loadConfig()
        config = saved
        if (!saved.isConfigured) {
            isConnected = false
            val msg = "URL Cloudflare Worker belum diisi. Isi URL di Pengaturan Space, lalu coba lagi."
            connectionStatus = msg
            onResult(false, msg)
            return
        }
        isTestingConnection = true
        connectionStatus = "Menguji koneksi Space..."
        scope.launch {
            val res = spaceClient.testHealth(saved)
            isTestingConnection = false
            res.onSuccess { okMsg ->
                isConnected = true
                connectionStatus = okMsg
                refreshNow()
                onResult(true, okMsg)
            }.onFailure { err ->
                isConnected = false
                val msg = err.localizedMessage ?: "Gagal terhubung ke Cloudflare Space"
                connectionStatus = msg
                onResult(false, msg)
            }
        }
    }

    fun createNewPrivateRoom(onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val fresh = spaceClient.createFreshPrivateConfig(config.displayName)
        updateConfig(fresh, onResult)
    }

    /** Daftar room Space yang tersimpan; diperbarui setiap konfigurasi berubah. */
    var spaceRooms by mutableStateOf(spaceClient.listRooms())
        private set

    fun selectSpaceRoom(name: String, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        val selected = spaceClient.selectRoom(name)
        if (selected == null) {
            onResult(false, "Room $name tidak ditemukan")
            return
        }
        updateConfig(selected, onResult)
    }

    fun deleteSpaceRoom(name: String) {
        spaceClient.removeRoom(name)
        config = spaceClient.loadConfig()
        spaceRooms = spaceClient.listRooms()
    }

    fun exportSpaceBackup(): String = spaceClient.exportBackup()

    fun importSpaceBackup(text: String): Int {
        val restored = spaceClient.importBackup(text)
        config = spaceClient.loadConfig()
        spaceRooms = spaceClient.listRooms()
        return restored
    }

    fun startPolling() {
        if (!config.isConfigured) return
        if (pollingJob?.isActive == true) return
        pollingJob = scope.launch {
            fetchIncremental(initial = messages.isEmpty())
            while (isActive) {
                delay(2500L)
                fetchIncremental(initial = false)
            }
        }
    }

    fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    fun cancelDispatch() {
        activeDispatchJobs.forEach { it.cancel() }
        activeDispatchJobs.clear()
        activeTurnCounts.clear()
        statusByAccount.clear()
        dispatchStatus = null
        activeDispatchAccountIds = emptySet()
    }

    fun refreshNow() {
        if (!config.isConfigured) return
        scope.launch {
            // initial=true membaca dari 0 dan mengganti daftar pesan; tidak
            // perlu me-reset lastMessageId di luar mutex fetch.
            fetchIncremental(initial = true)
        }
    }

    /**
     * Satu siklus fetch+commit sekaligus: polling dan refresh tidak boleh
     * saling menimpa `messages`/`lastMessageId` dari dua snapshot.
     */
    private suspend fun fetchIncremental(initial: Boolean) {
        fetchMutex.withLock { fetchIncrementalLocked(initial) }
    }

    private suspend fun fetchIncrementalLocked(initial: Boolean) {
        if (!config.isConfigured) return
        if (initial) isLoadingMessages = true
        var after = if (initial) 0L else lastMessageId
        val collected = mutableListOf<SpaceMessage>()
        var failure: Throwable? = null
        // Halaman berisi maksimal PAGE_LIMIT pesan (terlama lebih dulu), jadi terus
        // minta setelah id terakhir sampai halaman terakhir atau batas riwayat tercapai.
        while (true) {
            val res = spaceClient.fetchMessages(config, afterId = after)
            val fetched = res.getOrElse { err ->
                failure = err
                emptyList()
            }
            if (res.isFailure) break
            collected += fetched
            val newest = fetched.maxOfOrNull { it.id } ?: break
            if (newest <= after) break
            after = newest
            if (fetched.size < CloudflareSpaceClient.PAGE_LIMIT || collected.size >= MAX_ROOM_HISTORY) break
        }
        if (initial) isLoadingMessages = false
        val err = failure
        if (err != null) {
            // Kegagalan polling lanjutan juga berarti room TIDAK terhubung:
            // badge "Live" tidak boleh bertahan dari status lama.
            isConnected = false
            if (initial || errorMessage.isNullOrBlank()) {
                errorMessage = err.localizedMessage ?: "Gagal memuat pesan Space"
            }
            return
        }
        isConnected = true
        if (errorMessage?.contains("memuat", ignoreCase = true) == true) {
            errorMessage = null
        }
        if (initial) {
            messages = collected.takeLast(MAX_ROOM_HISTORY)
        } else if (collected.isNotEmpty()) {
            val existingIds = messages.map { it.id }.toHashSet()
            val appended = collected.filter { it.id !in existingIds }
            if (appended.isNotEmpty()) {
                messages = (messages + appended).takeLast(MAX_ROOM_HISTORY)
            }
        }
        lastMessageId = messages.maxOfOrNull { it.id } ?: lastMessageId
    }

    /** Riwayat room saat ini sebagai Markdown siap arsip. */
    fun exportHistoryMarkdown(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        return buildString {
            appendLine("# Muse Space #${config.normalizedRoom}")
            appendLine()
            appendLine("Server: ${config.normalizedBaseUrl}")
            appendLine("Pesan: ${messages.size}")
            appendLine()
            messages.sortedBy { it.id }.forEach { msg ->
                val waktu = if (msg.createdAt > 0) fmt.format(Date(msg.createdAt)) else "-"
                appendLine("## [${msg.id}] ${msg.sender} (${msg.role})")
                appendLine("_${waktu}_")
                appendLine()
                appendLine(msg.text)
                appendLine()
            }
        }
    }

    fun toggleMember(accountId: String) {
        selectedIds = if (accountId in selectedIds) {
            selectedIds - accountId
        } else {
            selectedIds + accountId
        }
    }

    fun insertMention(member: RoomMember) {
        selectedIds = selectedIds + member.account.id
        val current = draft
        draft = if (ACTIVE_MENTION_QUERY.containsMatchIn(current)) {
            ACTIVE_MENTION_QUERY.replace(current) { match ->
                val leadingSpace = match.groupValues[1]
                "$leadingSpace@${member.mention} "
            }
        } else {
            val sep = if (current.isEmpty() || current.endsWith(" ")) "" else " "
            "$current$sep@${member.mention} "
        }
    }

    fun removeSelectedMember(member: RoomMember) {
        selectedIds = selectedIds - member.account.id
        val tokenRegex = Regex("(?i)(?:^|\\s)@${Regex.escape(member.mention)}(?=\\s|$)")
        draft = tokenRegex.replace(draft, " ").replace(Regex("\\s{2,}"), " ").trimStart()
    }

    fun activeMentionQuery(): String? {
        val match = ACTIVE_MENTION_QUERY.find(draft) ?: return null
        return match.groupValues[2]
    }

    fun dismissMentionQuery() {
        draft = ACTIVE_MENTION_QUERY.replace(draft, "").trimEnd()
    }

    fun resolvedSelectedMembers(): List<RoomMember> {
        val mentionedIds = extractMentionedMembers(
            text = draft,
            roster = members,
            excludeAccountId = null
        ).map { it.account.id }.toSet()
        return members.filter { it.account.id in selectedIds || it.account.id in mentionedIds }
    }

    fun hasMessageBodyText(): Boolean {
        var stripped = ROOM_MENTION.replace(draft, " ")
        members.forEach { member ->
            if (member.account.label.isNotBlank()) {
                val labelRe = Regex(
                    "(?<![\\p{L}\\p{N}_@])@${Regex.escape(member.account.label.trim())}(?![\\p{L}\\p{N}_])",
                    RegexOption.IGNORE_CASE
                )
                stripped = labelRe.replace(stripped, " ")
            }
        }
        return stripped.trim().isNotEmpty()
    }

    fun addAttachments(context: Context, uris: List<Uri>): String? {
        if (uris.isEmpty()) return null
        val current = pendingAttachments.toMutableList()
        var warning: String? = null
        val resolver = context.contentResolver
        for (uri in uris) {
            if (current.size >= MAX_GROUP_ATTACHMENTS) {
                warning = "Maksimal $MAX_GROUP_ATTACHMENTS lampiran per pesan."
                break
            }
            if (current.any { it.uri == uri }) continue
            var name = "lampiran_${System.currentTimeMillis()}"
            var size = -1L
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (nameIdx >= 0) {
                                cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                            }
                            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                                size = cursor.getLong(sizeIdx)
                            }
                        }
                    }
            }
            if (size > MAX_ATTACHMENT_BYTES) {
                warning = "Ukuran file maksimal 6 MB per lampiran ($name terlalu besar)."
                continue
            }
            val mime = resolver.getType(uri)?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
            current.add(
                PendingGroupAttachment(
                    id = "${SystemClock.elapsedRealtimeNanos()}_${current.size}",
                    uri = uri,
                    fileName = name,
                    mimeType = mime,
                    sizeBytes = size.coerceAtLeast(0L)
                )
            )
        }
        pendingAttachments = current
        return warning
    }

    fun removeAttachment(id: String) {
        pendingAttachments = pendingAttachments.filterNot { it.id == id }
    }

    fun appendDictatedText(spoken: String) {
        val clean = spoken.trim()
        if (clean.isEmpty()) return
        val current = draft
        val sep = if (current.isEmpty() || current.endsWith(" ") || current.endsWith("\n")) "" else " "
        draft = "$current$sep$clean"
    }

    fun transcribeRecordedAudio(
        audioBytes: ByteArray,
        onFinished: (errorMsg: String?) -> Unit = {}
    ) {
        if (isTranscribingVoice) return
        if (audioBytes.size < 512) {
            onFinished("Rekaman terlalu pendek. Tahan atau bicara sedikit lebih lama.")
            return
        }
        isTranscribingVoice = true
        errorMessage = null
        val activeConfig = config
        scope.launch {
            val base64 = withContext(Dispatchers.IO) {
                Base64.encodeToString(audioBytes, Base64.NO_WRAP)
            }
            val result = spaceClient.transcribeAudio(activeConfig, base64, language = "id")
            isTranscribingVoice = false
            result.onSuccess { text ->
                if (text.isNotBlank()) {
                    appendDictatedText(text)
                    onFinished(null)
                } else {
                    onFinished("Suara tidak terdengar jelas, coba ulangi.")
                }
            }.onFailure { err ->
                onFinished(err.localizedMessage ?: "Gagal mengubah suara menjadi teks.")
            }
        }
    }

    fun agentPromptFor(member: RoomMember): String =
        spaceClient.buildAgentInstructionPrompt(config, member)

    fun startReplyTo(message: SpaceMessage): RoomMember? {
        replyingTo = message
        val matched = findMemberForMessage(message)
        if (matched != null) {
            selectedIds = selectedIds + matched.account.id
        }
        return matched
    }

    fun tagMemberOnlyFromMessage(message: SpaceMessage): RoomMember? {
        // Swipe right: tag account only without quoting the message
        replyingTo = null
        val matched = findMemberForMessage(message)
        if (matched != null) {
            selectedIds = selectedIds + matched.account.id
            if (!draft.contains("@${matched.mention}", ignoreCase = true)) {
                val sep = if (draft.isEmpty() || draft.endsWith(" ")) "" else " "
                draft = "$draft$sep@${matched.mention} "
            }
            return matched
        }
        if (activeMentionQuery() == null) {
            val sep = if (draft.isEmpty() || draft.endsWith(" ")) "" else " "
            draft = "$draft$sep@"
        }
        return null
    }

    private fun findMemberForMessage(message: SpaceMessage): RoomMember? {
        if (message.role == "agent") {
            return members.firstOrNull {
                it.account.label.equals(message.sender, ignoreCase = true) ||
                    it.mention.equals(message.sender, ignoreCase = true)
            }
        }
        val firstMention = message.mentions.firstOrNull()
        if (!firstMention.isNullOrBlank()) {
            return members.firstOrNull { it.mention.equals(firstMention, ignoreCase = true) }
        }
        return null
    }

    fun deleteMessage(message: SpaceMessage) {
        if (!config.isConfigured) return
        if (replyingTo?.id == message.id) {
            replyingTo = null
        }
        messages = messages.filterNot { it.id == message.id }
        val activeConfig = config
        scope.launch {
            spaceClient.deleteMessage(activeConfig, message.id).onFailure { err ->
                errorMessage = err.localizedMessage ?: "Gagal menghapus pesan"
                refreshNow()
            }
        }
    }

    fun resendMessageToAgents(message: SpaceMessage) {
        if (!config.isConfigured || webBridge == null) return
        val mentionedMembers = if (message.mentions.isNotEmpty()) {
            val lowerSet = message.mentions.map { compactMentionKey(it) }.toSet()
            members.filter {
                compactMentionKey(it.mention) in lowerSet ||
                    compactMentionKey(it.account.label) in lowerSet
            }
        } else {
            extractMentionedMembers(message.text, members, excludeAccountId = null)
        }
        val targets = mentionedMembers.ifEmpty {
            members.filter { it.hasSavedCookie }.take(6).ifEmpty { members.take(1) }
        }
        if (targets.isEmpty()) return
        errorMessage = null
        launchParallelAgentRelay(
            activeConfig = config,
            targets = targets,
            roster = members,
            latestUserText = message.text,
            replyTo = null,
            fromSender = null,
            relayDepth = 0,
            afterMessageId = message.id
        )
    }

    fun clearReplyTarget() {
        replyingTo = null
    }

    fun clearHistory() {
        if (!config.isConfigured || isSending) return
        cancelDispatch()
        replyingTo = null
        scope.launch {
            spaceClient.clearRoom(config).onSuccess {
                messages = emptyList()
                lastMessageId = 0L
                errorMessage = null
            }.onFailure { err ->
                errorMessage = err.localizedMessage ?: "Gagal membersihkan room"
            }
        }
    }

    fun invalidate(accountId: String) {
        if (accountId in activeDispatchAccountIds) {
            activeDispatchAccountIds = activeDispatchAccountIds - accountId
            if (activeDispatchAccountIds.isEmpty()) cancelDispatch()
        }
        members = members.filterNot { it.account.id == accountId }
        selectedIds = selectedIds - accountId
    }

    fun send(context: Context): String? {
        if (!config.isConfigured) return "Atur URL Cloudflare Space terlebih dahulu."
        if (isSending) return "Sedang mengirim pesan..."

        val rawInput = draft.trim()
        val attachedItems = pendingAttachments.toList()
        if (rawInput.isEmpty() && attachedItems.isEmpty()) return "Tulis pesan atau lampirkan file terlebih dahulu."

        val explicitRecipients = resolvedSelectedMembers()
        val dispatchTargets = if (explicitRecipients.isNotEmpty()) {
            explicitRecipients
        } else {
            members.filter { it.hasSavedCookie }.take(6).ifEmpty { members.take(1) }
        }

        val replyTarget = replyingTo
        val mentionHandles = explicitRecipients.map { it.mention }
        val effectiveInput = rawInput.ifEmpty {
            if (attachedItems.size == 1) "Tolong periksa file lampiran ini." else "Tolong periksa ${attachedItems.size} file lampiran ini."
        }
        val bodyText = buildString {
            val missingPrefix = explicitRecipients
                .filter { member -> !effectiveInput.contains("@${member.mention}", ignoreCase = true) }
                .joinToString(" ") { "@${it.mention}" }
            if (missingPrefix.isNotEmpty()) {
                append(missingPrefix)
                append(" ")
            }
            append(effectiveInput)
        }
        val attachmentBadgeLines = if (attachedItems.isNotEmpty()) {
            attachedItems.joinToString("\n") { item ->
                val sizeLabel = formatAttachmentSize(item.sizeBytes)
                if (sizeLabel.isNotEmpty()) "📎 ${item.fileName} ($sizeLabel)" else "📎 ${item.fileName}"
            }
        } else {
            ""
        }
        val displayBody = if (attachmentBadgeLines.isNotEmpty()) {
            "$bodyText\n$attachmentBadgeLines"
        } else {
            bodyText
        }
        val formattedText = if (replyTarget != null) {
            val snippet = replyTarget.text.replace('\n', ' ').trim().take(90)
            "↩ ${replyTarget.sender}: \"$snippet\"\n$displayBody"
        } else {
            displayBody
        }

        isSending = true
        errorMessage = null
        draft = ""
        selectedIds = emptySet()
        pendingAttachments = emptyList()
        replyingTo = null

        val activeConfig = config
        val currentRoster = members
        val appContext = context.applicationContext

        scope.launch {
            val localPayloads = if (attachedItems.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    readAttachmentPayloads(appContext, attachedItems)
                }
            } else {
                emptyList()
            }
            if (attachedItems.isNotEmpty() && localPayloads.isEmpty()) {
                isSending = false
                draft = rawInput
                pendingAttachments = attachedItems
                replyingTo = replyTarget
                errorMessage = "Gagal membaca file lampiran (pastikan ukuran <= 6 MB)."
                return@launch
            }

            val res = spaceClient.postMessage(
                config = activeConfig,
                sender = activeConfig.displayName,
                text = formattedText,
                mentions = mentionHandles,
                role = "user"
            )
            isSending = false
            res.onSuccess { created ->
                if (messages.none { it.id == created.id }) {
                    messages = (messages + created).takeLast(200)
                }
                // Jangan majukan lastMessageId dari POST lokal: pesan lain
                // yang belum ter-fetch ber-id lebih kecil akan terlewat
                // permanen. Polling berikutnya mengambil semuanya dan
                // dedupe berdasarkan id.
                isConnected = true

                if (webBridge != null && dispatchTargets.isNotEmpty()) {
                    launchParallelAgentRelay(
                        activeConfig = activeConfig,
                        targets = dispatchTargets,
                        roster = currentRoster,
                        latestUserText = bodyText,
                        replyTo = replyTarget,
                        fromSender = null,
                        relayDepth = 0,
                        afterMessageId = created.id,
                        attachments = localPayloads
                    )
                }
            }.onFailure { err ->
                draft = rawInput
                pendingAttachments = attachedItems
                replyingTo = replyTarget
                errorMessage = err.localizedMessage ?: "Gagal mengirim pesan ke Space"
            }
        }
        return null
    }

    private fun publishAggregateStatus() {
        val activeIds = activeTurnCounts.entries
            .filter { it.value.get() > 0 }
            .map { it.key }
            .toSet()
        activeDispatchAccountIds = activeIds
        val activeMembers = members.filter { it.account.id in activeIds }
        dispatchStatus = when (activeMembers.size) {
            0 -> null
            1 -> {
                val only = activeMembers.first()
                statusByAccount[only.account.id] ?: "${only.account.label} sedang menjawab..."
            }
            else -> {
                val names = activeMembers.joinToString(", ") { it.account.label }
                "Berjalan paralel (${activeMembers.size} akun): $names"
            }
        }
    }

    private fun launchParallelAgentRelay(
        activeConfig: SpaceConfig,
        targets: List<RoomMember>,
        roster: List<RoomMember>,
        latestUserText: String,
        replyTo: SpaceMessage?,
        fromSender: String? = null,
        relayDepth: Int = 0,
        afterMessageId: Long,
        attachments: List<LocalAttachmentPayload> = emptyList()
    ) {
        val bridge = webBridge ?: return
        val job = scope.launch {
            val failures = mutableListOf<String>()
            val readyTargets = mutableListOf<RoomMember>()

            // hasSavedCookie hanyalah petunjuk UI yang bisa basi (cookie
            // profil belum ter-flush / profil belum dibuka sesi ini).
            // Jangan menolak dispatch karenanya: bridge membuka WebView
            // dan memeriksa halaman hidup, lalu melaporkan LOGIN_REQUIRED
            // hanya bila halaman itu benar-benar meminta login.
            for (member in targets) {
                readyTargets.add(member)
            }

            if (readyTargets.isEmpty()) {
                if (failures.isNotEmpty()) errorMessage = failures.distinct().joinToString(" | ")
                return@launch
            }

            val snapshotMessages = messages.toList()
            val baselineIdForTurn = lastMessageId.coerceAtLeast(afterMessageId)
            readyTargets.forEach { member ->
                activeTurnCounts.computeIfAbsent(member.account.id) { AtomicInteger(0) }.incrementAndGet()
                val initialStatus = if (!fromSender.isNullOrBlank()) {
                    "Estafet $fromSender -> ${member.account.label}..."
                } else {
                    "Bangun..."
                }
                statusByAccount[member.account.id] = initialStatus
            }
            publishAggregateStatus()

            try {
                coroutineScope {
                    readyTargets.map { member ->
                        async(Dispatchers.Default) {
                            val mutex = accountMutexes.computeIfAbsent(member.account.id) { Mutex() }
                            try {
                                mutex.withLock {
                                    val turnResult = bridge.dispatchTurn(
                                        member = member,
                                        roomName = activeConfig.normalizedRoom,
                                        allMembers = roster,
                                        recentMessages = snapshotMessages,
                                        latestUserText = latestUserText,
                                        replyTo = replyTo,
                                        fromSender = fromSender,
                                        relayDepth = relayDepth,
                                        attachments = attachments,
                                        onProgress = { status ->
                                            val labeledStatus = if (!fromSender.isNullOrBlank()) {
                                                "Estafet: $status"
                                            } else {
                                                status
                                            }
                                            statusByAccount[member.account.id] = labeledStatus
                                            scope.launch(Dispatchers.Main) { publishAggregateStatus() }
                                        }
                                    )

                                    withContext(Dispatchers.Main) {
                                        turnResult.onSuccess { replyText ->
                                            fetchIncremental(initial = false)
                                            val estafetTargets = extractMentionedMembers(
                                                text = replyText,
                                                roster = roster,
                                                excludeAccountId = member.account.id
                                            )
                                            val existingPosted = messages.lastOrNull {
                                                it.id > baselineIdForTurn &&
                                                    it.role == "agent" &&
                                                    it.sender.equals(member.account.label, ignoreCase = true)
                                            }
                                            var publishedReply: SpaceMessage? = existingPosted
                                            if (existingPosted == null) {
                                                spaceClient.postMessage(
                                                    config = activeConfig,
                                                    sender = member.account.label,
                                                    text = replyText,
                                                    mentions = estafetTargets.map { it.mention },
                                                    role = "agent"
                                                ).onSuccess { savedReply ->
                                                    publishedReply = savedReply
                                                    if (messages.none { it.id == savedReply.id }) {
                                                        messages = (messages + savedReply).takeLast(200)
                                                    }
                                                    // lastMessageId hanya dimajukan oleh fetch.
                                                }.onFailure { err ->
                                                    val clean = err.localizedMessage?.takeIf { it.isNotBlank() } ?: "gagal simpan ke Space"
                                                    failures.add(
                                                        if (clean.contains("DNS") || clean.contains("koneksi", ignoreCase = true) || clean.contains("jaringan", ignoreCase = true)) {
                                                            clean
                                                        } else {
                                                            "${member.account.label}: $clean"
                                                        }
                                                    )
                                                }
                                            }

                                            // Automatic agent-to-agent estafet when this agent tags another Muse account
                                            val savedMsg = publishedReply
                                            if (savedMsg != null &&
                                                estafetTargets.isNotEmpty() &&
                                                relayDepth < MAX_AGENT_RELAY_DEPTH
                                            ) {
                                                launchParallelAgentRelay(
                                                    activeConfig = activeConfig,
                                                    targets = estafetTargets,
                                                    roster = roster,
                                                    latestUserText = replyText,
                                                    replyTo = savedMsg,
                                                    fromSender = member.account.label,
                                                    relayDepth = relayDepth + 1,
                                                    afterMessageId = savedMsg.id
                                                )
                                            }
                                        }.onFailure { err ->
                                            if (err is CancellationException) throw err
                                            failures.add(err.localizedMessage ?: "${member.account.label} gagal menjawab")
                                        }
                                    }
                                }
                            } finally {
                                markUnreadSuppressed(member.account.id, 5_000L)
                                withContext(Dispatchers.Main) {
                                    onAccountTurnFinished(member.account.id)
                                    val remaining = activeTurnCounts[member.account.id]?.decrementAndGet() ?: 0
                                    if (remaining <= 0) {
                                        activeTurnCounts.remove(member.account.id)
                                        statusByAccount.remove(member.account.id)
                                    }
                                    publishAggregateStatus()
                                }
                            }
                        }
                    }.awaitAll()
                }
            } finally {
                publishAggregateStatus()
            }

            if (failures.isNotEmpty()) {
                errorMessage = failures.distinct().joinToString(" | ")
            }
        }
        activeDispatchJobs.add(job)
        job.invokeOnCompletion { activeDispatchJobs.remove(job) }
    }
}

private const val MAX_AGENT_RELAY_DEPTH = 4
private const val MAX_GROUP_ATTACHMENTS = 3
private const val MAX_ATTACHMENT_BYTES = 6L * 1024L * 1024L
private val ROOM_MENTION = Regex("(?<![\\p{L}\\p{N}_@])@([a-zA-Z0-9_-]+)")
private val ACTIVE_MENTION_QUERY = Regex("(^|\\s)@([a-zA-Z0-9_-]*)$")

private fun readAttachmentPayloads(
    context: Context,
    items: List<PendingGroupAttachment>
): List<LocalAttachmentPayload> {
    val resolver = context.contentResolver
    return items.mapNotNull { item ->
        runCatching {
            val bytes = resolver.openInputStream(item.uri)?.use { input ->
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(chunk)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_ATTACHMENT_BYTES) return@use null
                    buf.write(chunk, 0, read)
                }
                buf.toByteArray()
            } ?: return@mapNotNull null
            if (bytes.isEmpty()) return@mapNotNull null
            LocalAttachmentPayload(
                fileName = item.fileName,
                mimeType = item.mimeType,
                base64Data = Base64.encodeToString(bytes, Base64.NO_WRAP)
            )
        }.getOrNull()
    }
}

internal fun formatAttachmentSize(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = bytes / 1024.0
    return if (kb >= 1024.0) {
        String.format(Locale.US, "%.1f MB", kb / 1024.0)
    } else {
        "${kb.toInt().coerceAtLeast(1)} KB"
    }
}

private fun compactMentionKey(raw: String): String =
    raw.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "")

private fun extractMentionedMembers(
    text: String,
    roster: List<RoomMember>,
    excludeAccountId: String?
): List<RoomMember> {
    if (text.isBlank() || roster.isEmpty()) return emptyList()
    val handleKeys = ROOM_MENTION.findAll(text)
        .map { compactMentionKey(it.groupValues[1]) }
        .filter { it.isNotEmpty() }
        .toSet()

    return roster.filter { candidate ->
        if (excludeAccountId != null && candidate.account.id == excludeAccountId) return@filter false
        val mentionKey = compactMentionKey(candidate.mention)
        val labelKey = compactMentionKey(candidate.account.label)
        val matchedHandle = mentionKey in handleKeys || (labelKey.isNotEmpty() && labelKey in handleKeys)
        if (matchedHandle) return@filter true

        // Also match spaced @Account Label mentions (e.g. "@Muse 1" or "@Konten Kreator")
        val labelPattern = Regex(
            "(?<![\\p{L}\\p{N}_@])@${Regex.escape(candidate.account.label.trim())}(?![\\p{L}\\p{N}_])",
            RegexOption.IGNORE_CASE
        )
        candidate.account.label.isNotBlank() && labelPattern.containsMatchIn(text)
    }
}

private const val MAX_ROOM_HISTORY = 500

private fun buildRoomMembers(
    accounts: List<MuseAccount>,
    cookieAccountIds: Set<String>
): List<RoomMember> {
    val used = mutableSetOf<String>()
    return accounts.map { account ->
        val base = account.label.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifEmpty { "muse" }
        var mention = base
        var suffix = 2
        while (!used.add(mention)) mention = "$base-${suffix++}"
        RoomMember(
            account = account,
            mention = mention,
            hasSavedCookie = account.id in cookieAccountIds
        )
    }
}
