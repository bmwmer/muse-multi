package com.museai.container

import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.webkit.WebView
import com.museai.container.ui.MuseAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Bridges Cloudflare Space group turns with each account's isolated muse.ai WebView.
 * Runs inside the full-size background host with synthetic native touch pokes and
 * visibility keepalive so muse.ai wakes, submits, and streams replies fully in the background.
 */
internal data class LocalAttachmentPayload(
    val fileName: String,
    val mimeType: String,
    val base64Data: String
)

internal class SpaceWebViewBridge(
    private val prepareAccountWebView: (MuseAccount) -> WebView?
) {
    suspend fun warmAccounts(members: List<RoomMember>) = coroutineScope {
        members.filter { it.hasSavedCookie }
            .take(6)
            .map { member ->
                async(Dispatchers.Default) {
                    try {
                        val webView = withContext(Dispatchers.Main) {
                            prepareAccountWebView(member.account)
                        } ?: return@async false
                        pokeWebView(webView)
                        awaitComposerReady(webView, member.account.label) {}
                            .let { ready ->
                                if (ready == ComposerState.READY) {
                                    pokeWebView(webView)
                                    true
                                } else {
                                    false
                                }
                            }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                }
            }
            .awaitAll()
    }

    suspend fun dispatchTurn(
        member: RoomMember,
        roomName: String,
        allMembers: List<RoomMember>,
        recentMessages: List<SpaceMessage>,
        latestUserText: String,
        replyTo: SpaceMessage? = null,
        fromSender: String? = null,
        relayDepth: Int = 0,
        attachments: List<LocalAttachmentPayload> = emptyList(),
        onProgress: (String) -> Unit
    ): Result<String> {
        val account = member.account
        onProgress("Membangunkan ${account.label}...")

        val webView = withContext(Dispatchers.Main) {
            prepareAccountWebView(account)
        } ?: return Result.failure(IllegalStateException("Gagal menyiapkan WebView untuk ${account.label}"))

        // Wake Chromium compositor + muse.ai VM/focus immediately in background
        pokeWebView(webView)

        // 1. Wait for muse.ai chat composer to appear
        val readyState = awaitComposerReady(webView, account.label, onProgress)
        if (readyState == ComposerState.LOGIN_REQUIRED) {
            return Result.failure(
                IllegalStateException("${account.label} belum login di muse.ai. Buka tab Akun untuk login dulu.")
            )
        }
        if (readyState != ComposerState.READY) {
            return Result.failure(
                IllegalStateException("Halaman chat ${account.label} belum siap. Coba buka akun sekali lalu ulangi.")
            )
        }

        // 2. Capture baseline before injecting prompt
        val baselineJson = evalJson(webView, CAPTURE_BASELINE_JS)
        val baselineUserCount = baselineJson?.optInt("userCount", 0) ?: 0
        val baselineAssistantCount = baselineJson?.optInt("assistantCount", 0) ?: 0
        val baselineLastAssistantText = baselineJson?.optString("lastAssistantText", "") ?: ""

        // 3. Build compact group context prompt
        val prompt = buildTurnPrompt(
            member = member,
            roomName = roomName,
            allMembers = allMembers,
            recentMessages = recentMessages,
            latestUserText = latestUserText,
            replyTo = replyTo,
            fromSender = fromSender,
            relayDepth = relayDepth,
            attachments = attachments
        )

        if (attachments.isNotEmpty()) {
            onProgress("Melampirkan ${attachments.size} file ke ${account.label}...")
        } else {
            onProgress("Mengirim ke ${account.label}...")
        }
        val submitted = submitPrompt(webView, prompt, attachments)
        if (!submitted) {
            return Result.failure(
                IllegalStateException("Gagal mengirim pesan ke kotak chat ${account.label}.")
            )
        }

        // 4. Wait for assistant reply to stream and stabilize while keeping background WebView awake
        onProgress("${account.label} sedang menjawab...")
        val cleanMarker = latestUserText
            .lineSequence()
            .map { it.replace(Regex("[*_`#>]+"), "").trim() }
            .firstOrNull { it.length >= 6 }
            ?.take(72)
            ?: latestUserText.trim().take(72)
        val reply = awaitAssistantReply(
            webView = webView,
            baselineUserCount = baselineUserCount,
            baselineAssistantCount = baselineAssistantCount,
            baselineLastAssistantText = baselineLastAssistantText,
            userMessageMarker = cleanMarker,
            onStillThinking = { sec ->
                if (sec >= 8) {
                    onProgress("${account.label} memproses (${sec}d)...")
                }
            }
        )

        return if (!reply.isNullOrBlank()) {
            Result.success(cleanReplyText(reply))
        } else {
            Result.failure(
                IllegalStateException(
                    "${account.label}: balasan belum terbaca. Cek halaman Muse akun ini."
                )
            )
        }
    }

    private enum class ComposerState { READY, LOGIN_REQUIRED, TIMEOUT }

    private suspend fun awaitComposerReady(
        webView: WebView,
        label: String,
        onProgress: (String) -> Unit = {}
    ): ComposerState {
        var loginHits = 0
        for (attempt in 0 until 52) {
            val probe = evalJson(webView, PROBE_COMPOSER_JS)
            if (probe != null) {
                val hasComposer = probe.optBoolean("hasComposer", false)
                val looksLogin = probe.optBoolean("looksLogin", false)
                val onMuse = probe.optBoolean("onMuse", false)
                if (hasComposer && onMuse) {
                    return ComposerState.READY
                }
                if (looksLogin) {
                    loginHits++
                    if (loginHits >= 10) {
                        return ComposerState.LOGIN_REQUIRED
                    }
                } else {
                    loginHits = 0
                }
                if (attempt == 4 || attempt == 14 || attempt == 28) {
                    pokeWebView(webView)
                }
                if (attempt == 10) {
                    onProgress("Memuat muse.ai untuk $label...")
                }
            }
            delay(250L)
        }
        return ComposerState.TIMEOUT
    }

    private suspend fun submitPrompt(
        webView: WebView,
        prompt: String,
        attachments: List<LocalAttachmentPayload> = emptyList()
    ): Boolean {
        if (attachments.isNotEmpty()) {
            attachFilesToWebView(webView, attachments)
        }

        // Real native tap on composer first so React/ProseMirror treats it as a trusted user interaction
        val composerRect = evalJson(webView, COMPOSER_RECT_JS)
        if (composerRect != null && composerRect.optBoolean("found", false)) {
            dispatchNativeTap(
                webView = webView,
                cssX = composerRect.optDouble("cx", 0.0).toFloat(),
                cssY = composerRect.optDouble("cy", 0.0).toFloat(),
                viewportW = composerRect.optDouble("vw", 0.0).toFloat(),
                viewportH = composerRect.optDouble("vh", 0.0).toFloat()
            )
            delay(60L)
        }

        val quoted = JSONObject.quote(prompt)
        val injectResult = evalJson(webView, buildInjectPromptJs(quoted))
        if (injectResult?.optBoolean("injected", false) != true) {
            Log.w(TAG, "Inject failed: $injectResult")
            return false
        }

        delay(140L)

        // Try native trusted tap directly on the Send button coordinates first
        val sendRect = evalJson(webView, FIND_SEND_BUTTON_RECT_JS)
        var nativeClicked = false
        if (sendRect != null && sendRect.optBoolean("found", false)) {
            dispatchNativeTap(
                webView = webView,
                cssX = sendRect.optDouble("cx", 0.0).toFloat(),
                cssY = sendRect.optDouble("cy", 0.0).toFloat(),
                viewportW = sendRect.optDouble("vw", 0.0).toFloat(),
                viewportH = sendRect.optDouble("vh", 0.0).toFloat()
            )
            nativeClicked = true
            delay(220L)
            if (evalJson(webView, CHECK_COMPOSER_EMPTY_JS)?.optBoolean("isEmpty", false) == true) {
                return true
            }
        }

        // JS click fallback if native tap didn't clear composer
        val clickResult = evalJson(webView, CLICK_SEND_JS)
        delay(280L)
        if (evalJson(webView, CHECK_COMPOSER_EMPTY_JS)?.optBoolean("isEmpty", false) == true ||
            clickResult?.optBoolean("clicked", false) == true
        ) {
            return true
        }

        // Enter key fallback
        evalJson(webView, PRESS_ENTER_JS)
        delay(320L)
        val finalCheck = evalJson(webView, CHECK_COMPOSER_EMPTY_JS)
        return finalCheck?.optBoolean("isEmpty", false) == true || nativeClicked
    }

    private suspend fun attachFilesToWebView(
        webView: WebView,
        attachments: List<LocalAttachmentPayload>
    ) {
        evalJson(webView, "window.__musePendingFiles = []; JSON.stringify({ ok: true });")
        for (file in attachments) {
            val nameQ = JSONObject.quote(file.fileName)
            val mimeQ = JSONObject.quote(file.mimeType.ifBlank { "application/octet-stream" })
            val b64Q = JSONObject.quote(file.base64Data)
            evalJson(
                webView,
                "(function(){window.__musePendingFiles=window.__musePendingFiles||[];window.__musePendingFiles.push({name:$nameQ,type:$mimeQ,b64:$b64Q});return JSON.stringify({pushed:true});})();"
            )
        }
        val attachResult = evalJson(webView, COMMIT_ATTACH_FILES_JS)
        Log.d(TAG, "Attach files result: $attachResult")
        // Give Muse UI time to process/upload attached files before sending
        delay(900L)
        for (waitStep in 0 until 10) {
            val sendReady = evalJson(webView, FIND_SEND_BUTTON_RECT_JS)
            if (sendReady?.optBoolean("found", false) == true) break
            delay(450L)
        }
    }

    private suspend fun awaitAssistantReply(
        webView: WebView,
        baselineUserCount: Int,
        baselineAssistantCount: Int,
        baselineLastAssistantText: String,
        userMessageMarker: String,
        onStillThinking: (Int) -> Unit
    ): String? {
        val pollJs = buildPollReplyJs(
            baselineUserCount = baselineUserCount,
            baselineAssistantCount = baselineAssistantCount,
            baselineLastAssistantQuoted = JSONObject.quote(baselineLastAssistantText),
            userMessageMarkerQuoted = JSONObject.quote(userMessageMarker)
        )

        var lastCandidate = ""
        var lastChangedMs = 0L
        var lastNudgeMs = 0L
        var lastObservedGenerating = false
        val startMs = System.currentTimeMillis()
        val maxWaitMs = 600_000L

        while (System.currentTimeMillis() - startMs < maxWaitMs) {
            delay(350L)
            val elapsedMs = System.currentTimeMillis() - startMs
            onStillThinking((elapsedMs / 1000L).toInt())

            // Periodically nudge background WebView paint/focus so SSE streams never stall (never blind-tap viewport)
            if (elapsedMs - lastNudgeMs >= 1600L) {
                lastNudgeMs = elapsedMs
                nudgeBackgroundStream(webView)
            }

            val state = evalJson(webView, pollJs) ?: continue
            val isGenerating = state.optBoolean("isGenerating", false)
            lastObservedGenerating = isGenerating
            val nodeCandidate = state.optString("nodeCandidate", "").trim()
            val candidate = nodeCandidate.takeIf {
                it.length >= 2 && !isNoiseStatus(it, isGenerating)
            }.orEmpty()

            if (candidate.isNotEmpty()) {
                if (candidate != lastCandidate) {
                    lastCandidate = candidate
                    lastChangedMs = elapsedMs
                } else {
                    val stableForMs = elapsedMs - lastChangedMs
                    // Never publish an intermediate answer while Muse is still running tools or a task.
                    if (!isGenerating && stableForMs >= 10_000L) {
                        return lastCandidate
                    }
                }
            }
        }
        return lastCandidate.takeIf { it.length >= 2 && !lastObservedGenerating }
    }

    private suspend fun pokeWebView(webView: WebView) {
        withContext(Dispatchers.Main) {
            runCatching {
                webView.resumeTimers()
                webView.onResume()
                webView.requestLayout()
                webView.invalidate()
                webView.evaluateJavascript(KEEPALIVE_FRAME_JS, null)
            }
        }
        evalJson(webView, WAKE_MUSE_JS)
    }

    private suspend fun nudgeBackgroundStream(webView: WebView) {
        withContext(Dispatchers.Main) {
            runCatching {
                webView.resumeTimers()
                webView.onResume()
                webView.invalidate()
                webView.evaluateJavascript(KEEPALIVE_FRAME_JS, null)
            }
        }
    }

    private suspend fun dispatchNativeTap(
        webView: WebView,
        cssX: Float,
        cssY: Float,
        viewportW: Float,
        viewportH: Float
    ) {
        withContext(Dispatchers.Main) {
            runCatching {
                val viewW = webView.width.toFloat()
                val viewH = webView.height.toFloat()
                if (viewW <= 0f || viewH <= 0f || viewportW <= 0f || viewportH <= 0f) return@runCatching
                val pxX = (cssX / viewportW) * viewW
                val pxY = (cssY / viewportH) * viewH
                sendSyntheticTapPx(webView, pxX.coerceIn(2f, viewW - 2f), pxY.coerceIn(2f, viewH - 2f))
            }
        }
    }

    private fun sendSyntheticTapPx(webView: WebView, x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 32L, MotionEvent.ACTION_UP, x, y, 0)
        try {
            webView.dispatchTouchEvent(down)
            webView.dispatchTouchEvent(up)
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    private fun isNoiseStatus(text: String, isGenerating: Boolean): Boolean {
        val lower = text.trim().lowercase()
        val exactNoise = lower == "thinking..." ||
            lower == "thinking" ||
            lower == "loading..." ||
            lower == "generating..." ||
            lower == "mengetik..." ||
            lower == "searching the web..." ||
            lower == "working..." ||
            lower == "running..." ||
            lower == "checking..." ||
            lower.startsWith("connecting")
        if (exactNoise) return true
        if (isGenerating && lower.length < 48 && (
                lower.startsWith("checking") ||
                    lower.startsWith("running") ||
                    lower.startsWith("searching") ||
                    lower.startsWith("memeriksa") ||
                    lower.startsWith("sebentar")
                )
        ) {
            return true
        }
        return false
    }

    private fun cleanReplyText(raw: String): String {
        val junkLines = setOf(
            "copy", "copied", "copied!", "regenerate", "retry",
            "good response", "bad response", "like", "dislike", "share", "edit"
        )
        return raw.lines()
            .dropLastWhile { it.trim().lowercase() in junkLines || it.isBlank() }
            .joinToString("\n")
            .trim()
            .take(7600)
    }

    private fun buildTurnPrompt(
        member: RoomMember,
        roomName: String,
        allMembers: List<RoomMember>,
        recentMessages: List<SpaceMessage>,
        latestUserText: String,
        replyTo: SpaceMessage? = null,
        fromSender: String? = null,
        relayDepth: Int = 0,
        attachments: List<LocalAttachmentPayload> = emptyList()
    ): String {
        val others = allMembers
            .filter { it.account.id != member.account.id }
            .joinToString(", ") { "${it.account.label} (@${it.mention})" }
            .ifEmpty { "tidak ada" }

        val history = recentMessages.takeLast(8)
        val tasks = member.account.scheduledTasks.take(6)
        val senderLabel = fromSender?.takeIf { it.isNotBlank() }
        return buildString {
            appendLine("[Muse Space #$roomName] Kamu adalah ${member.account.label} (@${member.mention}). Anggota lain: $others.")
            if (tasks.isNotEmpty()) {
                appendLine("Daftar tugas terdeteksi di akunmu: ${tasks.joinToString("; ")}")
            }
            if (history.isNotEmpty()) {
                appendLine("Riwayat obrolan grup:")
                history.forEach { msg ->
                    val compact = msg.text.replace('\n', ' ').trim().take(360)
                    appendLine("- ${msg.sender}: $compact")
                }
            }
            if (replyTo != null && senderLabel == null) {
                val replySnippet = replyTo.text.replace('\n', ' ').trim().take(240)
                appendLine("Membalas pesan dari ${replyTo.sender}: \"$replySnippet\"")
            }
            if (attachments.isNotEmpty()) {
                appendLine("Lampiran file yang disertakan langsung di chat ini: ${attachments.joinToString(", ") { it.fileName }}.")
            }
            if (senderLabel != null) {
                appendLine("Pesan estafet dari $senderLabel untuk kamu: $latestUserText")
                appendLine("Pesan terbaru adalah tugas estafet dari $senderLabel yang men-tag kamu di Muse Multi. Kerjakan tugas itu sampai tuntas menggunakan kemampuan dan tools Muse yang tersedia pada akun ini.")
            } else {
                appendLine("Pesan untuk kamu: $latestUserText")
                appendLine("Pesan terbaru adalah tugas spesifik dari pengguna yang men-tag kamu di Muse Multi. Kerjakan tugas itu sampai tuntas menggunakan kemampuan dan tools Muse yang tersedia pada akun ini.")
            }
            appendLine("Lakukan tindakan yang diminta sebelum membalas. Jangan berhenti pada rencana, konfirmasi, atau ringkasan cara mengerjakannya.")
            appendLine("Gunakan hanya informasi dan sumber yang jelas diperlukan untuk tugas tersebut. Jika tugas secara spesifik meminta memakai sidechat, memori, workspace, atau file tertentu, gunakan hanya konteks yang relevan dari sumber itu untuk menyelesaikannya. Jangan membuka atau mengungkap materi pribadi lain yang tidak diminta.")
            appendLine("Sesudah selesai, jelaskan dengan cukup rinci apa yang dikerjakan dan hasil konkretnya, termasuk file atau item yang dibuat/diubah, tanpa menyalin data pribadi yang tidak diperlukan. Jika tindakan benar-benar terhalang oleh izin, kebijakan akun, atau kemampuan Muse, jelaskan kendalanya dan langkah berikutnya; jangan mengaku selesai bila belum.")
            if (relayDepth < 4) {
                appendLine("Jika perlu mengoper/estafet ke anggota lain di grup, sebut @handle mereka (contoh dari daftar anggota lain) agar sistem otomatis memanggil mereka.")
            } else {
                appendLine("Ini giliran estafet terakhir, berikan jawaban penutup yang tuntas tanpa men-tag anggota lain.")
            }
            append("Balas di Group Room sebagai ${member.account.label} dengan penjelasan hasil yang substantif.")
        }
    }

    private suspend fun evalJson(webView: WebView, script: String): JSONObject? =
        withContext(Dispatchers.Main) {
            // A destroyed or hung WebView may never invoke the JS callback;
            // without a deadline the whole dispatch waits forever with no
            // status and no error. Time out as "no answer".
            withTimeoutOrNull(5_000L) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        webView.evaluateJavascript(script) { raw ->
                            if (!cont.isActive) return@evaluateJavascript
                            val parsed = parseEvaluatedJson(raw)
                            cont.resume(parsed)
                        }
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }

    private fun parseEvaluatedJson(raw: String?): JSONObject? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching {
            val unwrapped = if (raw.startsWith("\"") && raw.endsWith("\"")) {
                JSONObject("{\"v\":$raw}").getString("v")
            } else {
                raw
            }
            JSONObject(unwrapped)
        }.getOrNull()
    }

    companion object {
        private const val TAG = "SpaceWebViewBridge"

        private const val FIND_COMPOSER_FN = """
            function findComposer() {
              var candidates = [];
              var textareas = document.querySelectorAll('textarea');
              for (var i = 0; i < textareas.length; i++) {
                var ta = textareas[i];
                if (ta.disabled || ta.readOnly) continue;
                var r = ta.getBoundingClientRect();
                if (r.width >= 40 && r.height >= 16) candidates.push(ta);
              }
              var editables = document.querySelectorAll('[contenteditable="true"]');
              for (var j = 0; j < editables.length; j++) {
                var ed = editables[j];
                var er = ed.getBoundingClientRect();
                if (er.width >= 40 && er.height >= 16) candidates.push(ed);
              }
              if (candidates.length === 0) return null;
              candidates.sort(function(a, b) {
                return b.getBoundingClientRect().bottom - a.getBoundingClientRect().bottom;
              });
              return candidates[0];
            }
        """

        private const val QUERY_ASSISTANT_FN = """
            function queryAssistantNodes() {
              var primary = document.querySelectorAll(
                '[data-message-item][data-message-role="assistant"], ' +
                '[data-message-author-role="assistant"], ' +
                '[data-testid*="assistant-message" i], ' +
                '[aria-label*="Assistant message" i], ' +
                '[data-role="assistant"]'
              );
              if (primary && primary.length > 0) return Array.prototype.slice.call(primary);
              var fallback = document.querySelectorAll('main [class*="prose"], main article');
              return Array.prototype.slice.call(fallback || []);
            }
            function cleanText(el) {
              if (!el) return '';
              return String(el.innerText || el.textContent || '').trim();
            }
            function normalizeText(value) {
              return String(value || '').replace(/\s+/g, ' ').trim();
            }
            function isGeneratingNow() {
              var stopBtn = document.querySelector(
                'button[aria-label*="stop" i], button[data-testid*="stop" i], ' +
                '[data-streaming="true"], [aria-busy="true"], [data-status="running"], ' +
                '[data-state="running"], main [role="progressbar"], main [class*="animate-spin"]'
              );
              if (!stopBtn) return false;
              var r = stopBtn.getBoundingClientRect();
              return r.width > 0 && r.height > 0;
            }
        """

        private val WAKE_MUSE_JS = """
            (function() {
              try {
                try {
                  Object.defineProperty(document, 'hidden', { configurable: true, get: function() { return false; } });
                  Object.defineProperty(document, 'visibilityState', { configurable: true, get: function() { return 'visible'; } });
                } catch (e) {}
                window.dispatchEvent(new Event('focus'));
                document.dispatchEvent(new Event('visibilitychange'));
                // Click any sleeping VM / reconnect button if shown
                var btns = document.querySelectorAll('button');
                var wakeRe = /^(wake|resume|reconnect|start vm|start session|try again|retry connection)$/i;
                for (var i = 0; i < btns.length; i++) {
                  var b = btns[i];
                  if (b.disabled) continue;
                  var t = String(b.innerText || b.getAttribute('aria-label') || '').trim();
                  if (wakeRe.test(t)) {
                    var r = b.getBoundingClientRect();
                    if (r.width > 20 && r.height > 16) {
                      b.click();
                      return JSON.stringify({ woke: true, clicked: t });
                    }
                  }
                }
              } catch (e) {}
              return JSON.stringify({ woke: true });
            })();
        """.trimIndent()

        private val KEEPALIVE_FRAME_JS = """
            (function() {
              try {
                window.dispatchEvent(new Event('focus'));
                if (window.__museInBackground) {
                  var main = document.querySelector('main');
                  if (main && main.scrollHeight > main.clientHeight) {
                    main.scrollTop = main.scrollHeight;
                  }
                }
                requestAnimationFrame(function() {});
              } catch (e) {}
            })();
        """.trimIndent()

        private val COMPOSER_RECT_JS = """
            (function() {
              $FIND_COMPOSER_FN
              var el = findComposer();
              if (!el) return JSON.stringify({ found: false });
              var r = el.getBoundingClientRect();
              var cx = r.left + r.width * 0.5;
              var cy = r.top + r.height * 0.5;
              var hit = document.elementFromPoint(cx, cy);
              if (hit && !el.contains(hit) && !hit.contains(el)) {
                return JSON.stringify({ found: false, obstructed: true });
              }
              return JSON.stringify({
                found: true,
                cx: cx,
                cy: cy,
                vw: window.innerWidth || document.documentElement.clientWidth || 360,
                vh: window.innerHeight || document.documentElement.clientHeight || 720
              });
            })();
        """.trimIndent()

        private val FIND_SEND_BUTTON_RECT_JS = """
            (function() {
              $FIND_COMPOSER_FN
              var el = findComposer();
              function isVisibleEnabled(btn) {
                if (!btn || btn.disabled || btn.getAttribute('aria-disabled') === 'true') return false;
                var r = btn.getBoundingClientRect();
                return r.width > 12 && r.height > 12;
              }
              function pack(btn) {
                var r = btn.getBoundingClientRect();
                var cx = r.left + r.width * 0.5;
                var cy = r.top + r.height * 0.5;
                var hit = document.elementFromPoint(cx, cy);
                if (hit && !btn.contains(hit) && !hit.contains(btn)) {
                  return JSON.stringify({ found: false, obstructed: true });
                }
                return JSON.stringify({
                  found: true,
                  cx: cx,
                  cy: cy,
                  vw: window.innerWidth || document.documentElement.clientWidth || 360,
                  vh: window.innerHeight || document.documentElement.clientHeight || 720
                });
              }
              var directSelectors = [
                'button[data-testid*="send" i]',
                'button[aria-label*="send" i]',
                'button[aria-label*="submit" i]',
                'button[aria-label*="kirim" i]',
                'button[type="submit"]'
              ];
              for (var i = 0; i < directSelectors.length; i++) {
                var found = document.querySelectorAll(directSelectors[i]);
                for (var j = found.length - 1; j >= 0; j--) {
                  if (isVisibleEnabled(found[j])) return pack(found[j]);
                }
              }
              if (el) {
                var scope = el.closest('form') || (el.parentElement && el.parentElement.parentElement);
                if (scope) {
                  var btns = scope.querySelectorAll('button');
                  var ignoreRe = /attach|upload|file|image|photo|mic|voice|audio|plus|add|menu|close|stop|cancel|tool|model|search/i;
                  for (var k = btns.length - 1; k >= 0; k--) {
                    var b = btns[k];
                    if (!isVisibleEnabled(b)) continue;
                    var meta = (b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('data-testid') || '') + ' ' + (b.title || '') + ' ' + (b.innerText || '');
                    if (ignoreRe.test(meta)) continue;
                    return pack(b);
                  }
                }
              }
              return JSON.stringify({ found: false });
            })();
        """.trimIndent()

        private val COMMIT_ATTACH_FILES_JS = """
            (function() {
              $FIND_COMPOSER_FN
              try {
                var items = window.__musePendingFiles || [];
                window.__musePendingFiles = [];
                if (!items.length || typeof DataTransfer === 'undefined') {
                  return JSON.stringify({ attached: false, reason: 'empty_or_unsupported' });
                }
                var dt = new DataTransfer();
                for (var i = 0; i < items.length; i++) {
                  var it = items[i];
                  var bin = atob(it.b64 || '');
                  var bytes = new Uint8Array(bin.length);
                  for (var b = 0; b < bin.length; b++) bytes[b] = bin.charCodeAt(b);
                  var fileObj = new File([bytes], it.name || 'lampiran', { type: it.type || 'application/octet-stream' });
                  dt.items.add(fileObj);
                }
                var composer = findComposer();
                var targetInput = null;
                if (composer) {
                  var formScope = composer.closest('form') || (composer.parentElement && composer.parentElement.parentElement);
                  if (formScope) {
                    targetInput = formScope.querySelector('input[type="file"]');
                  }
                }
                if (!targetInput) {
                  var allInputs = document.querySelectorAll('input[type="file"]');
                  if (allInputs && allInputs.length > 0) {
                    targetInput = allInputs[allInputs.length - 1];
                  }
                }
                if (targetInput) {
                  try {
                    targetInput.files = dt.files;
                  } catch (e) {
                    Object.defineProperty(targetInput, 'files', { value: dt.files, configurable: true });
                  }
                  targetInput.dispatchEvent(new Event('input', { bubbles: true }));
                  targetInput.dispatchEvent(new Event('change', { bubbles: true }));
                  return JSON.stringify({ attached: true, method: 'file_input', count: dt.files.length });
                }
                if (composer) {
                  composer.focus();
                  try {
                    var pasteEv = new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: dt });
                    composer.dispatchEvent(pasteEv);
                  } catch (pe) {}
                  try {
                    var dropEv = new DragEvent('drop', { bubbles: true, cancelable: true, dataTransfer: dt });
                    composer.dispatchEvent(dropEv);
                  } catch (de) {}
                  return JSON.stringify({ attached: true, method: 'paste_drop', count: dt.files.length });
                }
                return JSON.stringify({ attached: false, reason: 'no_target' });
              } catch (err) {
                window.__musePendingFiles = [];
                return JSON.stringify({ attached: false, error: String(err && err.message || err) });
              }
            })();
        """.trimIndent()

        private val PROBE_COMPOSER_JS = """
            (function() {
              $FIND_COMPOSER_FN
              var host = (location.hostname || '').toLowerCase();
              var path = (location.pathname || '').toLowerCase();
              var onMuse = host.indexOf('muse.ai') !== -1;
              var composer = findComposer();
              var bodyTxt = ((document.body && document.body.innerText) || '').slice(0, 1200).toLowerCase();
              var looksLogin = !composer && (
                path.indexOf('login') !== -1 ||
                path.indexOf('signin') !== -1 ||
                path.indexOf('auth') !== -1 ||
                bodyTxt.indexOf('continue with meta') !== -1 ||
                bodyTxt.indexOf('sign in') !== -1 ||
                bodyTxt.indexOf('log in') !== -1
              );
              return JSON.stringify({
                onMuse: onMuse,
                hasComposer: !!composer,
                looksLogin: looksLogin,
                path: path
              });
            })();
        """.trimIndent()

        private val CAPTURE_BASELINE_JS = """
            (function() {
              $QUERY_ASSISTANT_FN
              var users = document.querySelectorAll(
                '[data-message-item][data-message-role="user"], ' +
                '[data-message-author-role="user"], ' +
                '[data-testid*="user-message" i], ' +
                '[data-role="user"]'
              );
              var assistants = queryAssistantNodes();
              var lastAssistant = assistants.length > 0 ? cleanText(assistants[assistants.length - 1]) : '';
              return JSON.stringify({
                userCount: users.length,
                assistantCount: assistants.length,
                lastAssistantText: lastAssistant
              });
            })();
        """.trimIndent()

        private fun buildInjectPromptJs(quotedPrompt: String): String = """
            (function() {
              $FIND_COMPOSER_FN
              var el = findComposer();
              if (!el) return JSON.stringify({ injected: false, reason: 'no_composer' });
              var text = $quotedPrompt;
              el.focus();
              if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {
                var proto = el.tagName === 'TEXTAREA' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                var setter = Object.getOwnPropertyDescriptor(proto, 'value');
                if (setter && setter.set) {
                  setter.set.call(el, text);
                } else {
                  el.value = text;
                }
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
              } else {
                try {
                  var sel = window.getSelection();
                  var range = document.createRange();
                  range.selectNodeContents(el);
                  sel.removeAllRanges();
                  sel.addRange(range);
                  if (!document.execCommand('insertText', false, text)) {
                    el.textContent = text;
                  }
                } catch (e) {
                  el.textContent = text;
                }
                el.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: text }));
              }
              return JSON.stringify({ injected: true, tag: el.tagName });
            })();
        """.trimIndent()

        private val CLICK_SEND_JS = """
            (function() {
              $FIND_COMPOSER_FN
              var el = findComposer();
              function isVisibleEnabled(btn) {
                if (!btn || btn.disabled || btn.getAttribute('aria-disabled') === 'true') return false;
                var r = btn.getBoundingClientRect();
                return r.width > 12 && r.height > 12;
              }
              var directSelectors = [
                'button[data-testid*="send" i]',
                'button[aria-label*="send" i]',
                'button[aria-label*="submit" i]',
                'button[aria-label*="kirim" i]',
                'button[type="submit"]'
              ];
              for (var i = 0; i < directSelectors.length; i++) {
                var found = document.querySelectorAll(directSelectors[i]);
                for (var j = found.length - 1; j >= 0; j--) {
                  if (isVisibleEnabled(found[j])) {
                    found[j].click();
                    return JSON.stringify({ clicked: true, mode: directSelectors[i] });
                  }
                }
              }
              if (el) {
                var scope = el.closest('form') || (el.parentElement && el.parentElement.parentElement);
                if (scope) {
                  var btns = scope.querySelectorAll('button');
                  var ignoreRe = /attach|upload|file|image|photo|mic|voice|audio|plus|add|menu|close|stop|cancel|tool|model|search/i;
                  for (var k = btns.length - 1; k >= 0; k--) {
                    var b = btns[k];
                    if (!isVisibleEnabled(b)) continue;
                    var meta = (b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('data-testid') || '') + ' ' + (b.title || '') + ' ' + (b.innerText || '');
                    if (ignoreRe.test(meta)) continue;
                    b.click();
                    return JSON.stringify({ clicked: true, mode: 'scope_last_btn' });
                  }
                }
              }
              return JSON.stringify({ clicked: false });
            })();
        """.trimIndent()

        private val PRESS_ENTER_JS = """
            (function() {
              $FIND_COMPOSER_FN
              var el = findComposer();
              if (!el) return JSON.stringify({ sent: false });
              el.focus();
              var opts = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true };
              el.dispatchEvent(new KeyboardEvent('keydown', opts));
              el.dispatchEvent(new KeyboardEvent('keypress', opts));
              el.dispatchEvent(new KeyboardEvent('keyup', opts));
              return JSON.stringify({ sent: true });
            })();
        """.trimIndent()

        private val CHECK_COMPOSER_EMPTY_JS = """
            (function() {
              $FIND_COMPOSER_FN
              var el = findComposer();
              if (!el) return JSON.stringify({ isEmpty: true });
              var txt = (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') ? (el.value || '') : (el.innerText || el.textContent || '');
              return JSON.stringify({ isEmpty: txt.trim().length === 0 });
            })();
        """.trimIndent()

        private fun buildPollReplyJs(
            baselineUserCount: Int,
            baselineAssistantCount: Int,
            baselineLastAssistantQuoted: String,
            userMessageMarkerQuoted: String
        ): String = """
            (function() {
              $QUERY_ASSISTANT_FN
              var users = Array.prototype.slice.call(document.querySelectorAll(
                '[data-message-item][data-message-role="user"], ' +
                '[data-message-author-role="user"], ' +
                '[data-testid*="user-message" i], ' +
                '[data-role="user"]'
              ));
              var marker = $userMessageMarkerQuoted;
              var sentUser = users.slice($baselineUserCount).find(function(node) {
                return marker && normalizeText(cleanText(node)).indexOf(normalizeText(marker)) !== -1;
              });
              var nextUser = sentUser ? users[users.indexOf(sentUser) + 1] : null;
              function followsSentUser(node) {
                if (!sentUser || node === sentUser) return false;
                var position = sentUser.compareDocumentPosition(node);
                if (!(position & Node.DOCUMENT_POSITION_FOLLOWING)) return false;
                return !nextUser || !!(node.compareDocumentPosition(nextUser) & Node.DOCUMENT_POSITION_FOLLOWING);
              }
              var nodes = queryAssistantNodes();
              var nodeCandidate = '';
              if (sentUser) {
                var replies = Array.prototype.filter.call(nodes, followsSentUser);
                nodeCandidate = replies.map(cleanText).filter(Boolean).join('\n\n');
              } else if (nodes.length > $baselineAssistantCount) {
                nodeCandidate = nodes.slice($baselineAssistantCount).map(cleanText).filter(Boolean).join('\n\n');
              } else if (nodes.length > 0) {
                var lastText = cleanText(nodes[nodes.length - 1]);
                if (lastText && lastText !== $baselineLastAssistantQuoted) {
                  nodeCandidate = lastText;
                }
              }
              return JSON.stringify({
                isGenerating: isGeneratingNow(),
                nodeCandidate: nodeCandidate
              });
            })();
        """.trimIndent()
    }
}
