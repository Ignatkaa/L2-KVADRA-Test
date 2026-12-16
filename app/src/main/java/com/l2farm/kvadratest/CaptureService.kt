package com.l2farm.kvadratest

import android.app.*
import android.content.*
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.content.ContentValues
import android.provider.MediaStore
import java.nio.ByteBuffer
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CaptureService : Service() {
    companion object {
        const val RESULT_CODE = "result_code"
        const val RESULT_DATA = "result_data"
        const val ACTION_STOP = "com.l2farm.kvadratest.STOP"
        const val CHANNEL = "capture"
        const val ACTION_SNAPSHOT = "com.l2farm.kvadratest.SNAPSHOT"
        const val ACTION_AUTO_START = "com.l2farm.kvadratest.AUTO_START"
        const val ACTION_SKILL_REFERENCE = "com.l2farm.kvadratest.SKILL_REFERENCE"
        const val EXTRA_AUTO_TOWN = "com.l2farm.kvadratest.ONE_TOWN_ON_DEATH"
        const val PREF_GAME_INPUT = GameAppSelector.PREF_GAME_INPUT
        const val PREF_DIAGNOSTIC_PNG = GameAppSelector.PREF_DIAGNOSTIC_PNG
        const val CAPTURE_TRACE = "captureTrace"
        const val ACTION_AUTO_STOP = "com.l2farm.kvadratest.AUTO_STOP"
    }
    private var projection: MediaProjection? = null
    private var display: android.hardware.display.VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var lastFrame = 0L
    private var mobScanAt = -1_000L
    private var oneSnapshotUntil = 0L
    private var oneSnapshotSeenAt = 0L
    private fun cancelOneSnapshot(message: String? = null) {
        if (oneSnapshotUntil > 0 && message != null)
            getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                .putString("snapshot",message).apply()
        oneSnapshotUntil = 0
        oneSnapshotSeenAt = 0
    }
    private var frames = 0
    private var startedAt = 0L
    private var snapshotSaved = false
    private var failureSnapshotSaved = false
    private var stopping = false
    private var skippedUiFrames = 0
    private var rejectedFrames = 0
    private val targetTracker = TargetCombatTracker()
    private val targetHistory = TargetTransitionHistory()
    private val attackImpact = AttackImpactMonitor()
    private val autoCombat = AutoCombatController()
    private val townGate = TownReturnGate()
    private var townSessionId = 0L
    private var townOptedIn = false
    private var firstDeathAt = -1L
    private var lastDeathAt = -1L
    private val targetNames = TargetNameRecognizer()
    private var allowedNames: Set<String> = emptySet()
    private var deniedNames: Set<String> = emptySet()
    private var skillTemplates: Map<Int,SkillTemplate> = emptyMap()
    private var skillCaptureUntil = 0L
    private var sessionGame: String? = null
    private var sessionWaitUntil = 0L
    private var sessionSawGame = false
    private var lastGameFrameAt = 0L
    private var lastImageTimestamp = 0L
    private var captureTrace = CaptureTrace()
    private var nextTraceWrite = 0L
    private var tracePublished = ""
    private fun publishTrace(now: Long, force: Boolean = false) {
        if (!force && now < nextTraceWrite) return
        nextTraceWrite = now + 1_000L
        val trace = captureTrace.describe(now)
        if (trace == tracePublished) return
        tracePublished = trace
        getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
            .putString(CAPTURE_TRACE,trace).apply()
    }
    private var captureRotation = -1
    private var lastWritten = ""

    @Suppress("DEPRECATION")
    private fun rotation(): Int = (getSystemService(WINDOW_SERVICE) as android.view.WindowManager)
        .defaultDisplay.rotation

    private fun stopControlAvailable(): Boolean {
        val n = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        return (stopOverlay.available && stopOverlay.visible) ||
            (n.areNotificationsEnabled() && n.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)
    }

    private val watch = Handler(Looper.getMainLooper())
    private val watchdog = object : Runnable {
        override fun run() {
            if (stopping) return
            val now = SystemClock.elapsedRealtime()
            if (oneSnapshotUntil > 0 && now >= oneSnapshotUntil)
                cancelOneSnapshot("Игра не подтверждена за 20 секунд; PNG не снят")
            if (autoCombat.running) {
                if (rotation() != captureRotation)
                    stopAutoCombat("Изменилась ориентация. Запусти наблюдение заново.")
                if (autoCombat.running && !stopControlAvailable())
                    stopAutoCombat("Недоступны кнопки остановки. Автобой остановлен.")
                autoCombat.timeCheck(now)
                if (autoCombat.running && firstDeathAt >= 0 &&
                    (now-lastDeathAt > 1_500L ||
                        now-firstDeathAt > autoCombat.configuredSettings().tapIntervalMs+2_000L))
                    stopAutoCombat("Подтверждение окна смерти истекло; «В город» не нажато.")
                if (autoCombat.running && !inputAuthorizedFor(sessionGame)) {
                    stopAutoCombat("Автобой выключен: разрешение на игровые касания отключено")
                } else if (autoCombat.running && sessionSawGame &&
                    TestAccessibilityService.instance?.isGameForeground() != true) {
                    stopAutoCombat("Игра ушла с экрана. Для продолжения нажми СТАРТ ещё раз.")
                } else if (autoCombat.running && ((sessionSawGame && now-lastGameFrameAt > 2_500L) ||
                    (!sessionSawGame && now >= sessionWaitUntil))) {
                    stopAutoCombat("Нет свежих кадров игры. Автобой остановлен.")
                }
                persistAutoStatus(now)
            }
            if (skillCaptureUntil in 1..now) {
                skillCaptureUntil = 0L
                getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                    .putString(SkillCalibration.CAPTURE_STATUS,"Кадр не снят: вернись в выбранную игру в течение 25 секунд.").apply()
            }
            expireArmedTapIfNeeded()
            if (projection != null) publishTrace(now)
            watch.postDelayed(this,250L)
        }
    }

    private fun inputAuthorizedFor(game: String?): Boolean =
        game != null && game == GameAppSelector.selected(this) &&
            getSharedPreferences("diagnostics",MODE_PRIVATE).getBoolean(PREF_GAME_INPUT,false)

    private lateinit var stopOverlay: CombatStopOverlay
    private val autoHistory = java.util.ArrayDeque<String>()
    private var lastAutoStatus = ""
    private var lastManualTapAt = 0L
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        stopOverlay = CombatStopOverlay(
            this,
            onStart = {
                // An explicit press on the floating START is treated exactly as
                // pressing the app's START control, with previously saved settings.
                if (projection != null && !autoCombat.running) {
                    startService(Intent(this,CaptureService::class.java)
                        .setAction(ACTION_AUTO_START))
                }
            },
            onStop = {
                stopAutoCombat("Автобой остановлен плавающей кнопкой СТОП")
            }
        )
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
            NotificationChannel(CHANNEL,"L2 screen diagnostics",NotificationManager.IMPORTANCE_LOW))
        watch.post(watchdog)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            cancelOneSnapshot("Захват остановлен; PNG не снят")
            stopAutoCombat("Аварийная остановка: захват экрана выключен")
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_AUTO_STOP) {
            stopAutoCombat("Автобой выключен кнопкой СТОП")
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_SNAPSHOT) {
            val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
            if (Build.VERSION.SDK_INT >= 29 && projection != null && !autoCombat.running &&
                TestAccessibilityService.instance != null && GameAppSelector.selected(this) != null &&
                !prefs.contains("testTapAction")) {
                oneSnapshotSeenAt = 0
                oneSnapshotUntil = SystemClock.elapsedRealtime()+20_000L
                prefs.edit().putString("snapshot","Открой игру в течение 20 секунд").apply()
            }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_SKILL_REFERENCE) {
            val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
            if (projection != null && !autoCombat.running && GameAppSelector.selected(this) != null &&
                TestAccessibilityService.instance != null) {
                skillCaptureUntil = SystemClock.elapsedRealtime() + 25_000L
                prefs.edit().remove("testTapAction").remove("testTapDeadline").putString(SkillCalibration.CAPTURE_STATUS,
                    "Переключись в игру в течение 25 секунд. Касаний не будет.").apply()
            }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_AUTO_START) {
            if (autoCombat.running) return START_NOT_STICKY
            val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
            val selected = GameAppSelector.selected(this)
            if (projection == null || !prefs.getBoolean("captureActive",false) ||
                TestAccessibilityService.instance == null || !inputAuthorizedFor(selected)) {
                prefs.edit().putString("autoStatus",
                    "Автобой не запущен: выбери игру, включи захват и явно разреши касания на стенде.")
                    .putBoolean("autoRunning",false).apply()
            } else if (!stopControlAvailable() && !stopOverlay.show(false)) {
                prefs.edit().putString("autoStatus",
                    "Нет кнопки СТОП поверх игры или в уведомлении. Разреши один из способов остановки.")
                    .putBoolean("autoRunning",false).apply()
            } else {
                val settings = CombatSettings.safe(
                    prefs.getInt("durationMinutes",3),
                    prefs.getLong("tapIntervalMs",2000L)
                )
                allowedNames = TargetNamePolicy.parse(prefs.getString("allowedTargetNames", "") ?: "")
                deniedNames = TargetNamePolicy.parse(prefs.getString("deniedTargetNames", "") ?: "")
                val profile = CombatProfile.parse(prefs.getString("combatSkills","").orEmpty())
                val game = requireNotNull(selected)
                val calibratedSlots = profile.skills.map { it.slot } + 5
                skillTemplates = calibratedSlots.mapNotNull { slot ->
                    SkillTemplate.parse(prefs.getString(SkillCalibration.key(game,slot),null))
                        ?.let { slot to it }
                }.toMap()
                skillCaptureUntil = 0
                cancelOneSnapshot("Запущен автобой; ручной PNG отменён")
                sessionGame = game
                sessionWaitUntil = SystemClock.elapsedRealtime() + 20_000L
                sessionSawGame = false
                lastGameFrameAt = 0L
                targetNames.clear()
                val autoStart = SystemClock.elapsedRealtime()
                autoCombat.start(autoStart,settings,profile)
                townSessionId++
                townOptedIn = intent.getBooleanExtra(EXTRA_AUTO_TOWN,false)
                firstDeathAt = -1L
                lastDeathAt = -1L
                townGate.start(townSessionId,autoStart,autoStart+settings.durationMs,townOptedIn)
                failureSnapshotSaved = false
                prefs.edit().remove("failureSnapshot")
                    .remove("failureSnapshotFrame").apply()
                targetTracker.reset()
                autoHistory.clear()
                lastAutoStatus = ""
                prefs.edit().remove("testTapAction").remove("testTapDeadline")
                    .remove("autoLastGesture").remove("deathStatus").remove("townResult")
                    .putString("autoHistory","")
                    .putString("overlayStatus",if(stopOverlay.available)
                        "Плавающие СТАРТ / СТОП доступны" else
                        "Плавающие кнопки недоступны; используй приложение и уведомление")
                    .apply()
                persistAutoStatus(SystemClock.elapsedRealtime())
            }
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY
        val code = intent?.getIntExtra(RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra(RESULT_DATA,Intent::class.java)
        else intent?.getParcelableExtra(RESULT_DATA) as? Intent
        if (code != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }
        startedAt = System.currentTimeMillis()
        mobScanAt = -1_000L
        getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
            .remove("visualMobScan").remove("deathStatus").remove("townResult").apply()
        startedAtElapsed = SystemClock.elapsedRealtime()
        captureTrace = CaptureTrace()
        tracePublished = ""
        nextTraceWrite = 0L
        snapshotSaved = false
        failureSnapshotSaved = false
        frames = 0
        lastFrame = 0L
        lastImageTimestamp = 0L
        skippedUiFrames = 0
        rejectedFrames = 0
        targetTracker.reset()
        targetNames.clear()
        allowedNames = emptySet()
        targetHistory.reset()
        attackImpact.reset()
        autoCombat.stop()
        autoHistory.clear()
        lastAutoStatus = ""
        lastManualTapAt = 0L
        getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
            .remove("last").remove("snapshot").remove("snapshotFrame").remove("transitionHistory")
            .remove("failureSnapshot").remove("failureSnapshotFrame")
            .remove("attackFeedback")
            .putBoolean("autoRunning",false)
            .putString("autoMode","OFF")
            .putString("autoStatus","Автобой выключен")
            .putString("autoHistory","")
            .remove("testTapAction").remove("testTapDeadline")
            .remove("testTapBlockedReason")
            .putBoolean("captureActive",false)
            .putString("testTapStatus","Одиночный тест касания не запрошен")
            .putInt("skippedUiFrames",0).putInt("rejectedFrames",0).apply()
        val stopIntent = Intent(this,CaptureService::class.java).setAction(ACTION_AUTO_STOP)
        val stopPending = PendingIntent.getService(
            this, 1007, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this,CHANNEL)
            .setContentTitle("L2 Hawkeye 2.6.1")
            .setContentText("Анализ кадров активен; вернитесь в L2Meta")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .addAction(Notification.Action.Builder(
                android.R.drawable.ic_delete,"СТОП БОЯ",stopPending).build())
            .build()
        startForeground(1,notification)
        try {
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val p = mgr.getMediaProjection(code,data)
            projection = p
            captureRotation = rotation()
            val metrics = resources.displayMetrics
            val w = metrics.widthPixels.coerceAtLeast(2)
            val h = metrics.heightPixels.coerceAtLeast(2)
            val r = ImageReader.newInstance(w,h,android.graphics.PixelFormat.RGBA_8888,2)
            reader = r
            p.registerCallback(object: MediaProjection.Callback() {
                override fun onStop() {
                    captureTrace.ended = "Android остановил захват"
                    publishTrace(SystemClock.elapsedRealtime(),force=true)
                    cancelOneSnapshot("Захват остановлен Android; PNG не снят")
                    stopAutoCombat("Android остановил захват экрана")
                    stopSelf()
                }
            },Handler(mainLooper))
            r.setOnImageAvailableListener({ source ->
                if (source !== reader || stopping) return@setOnImageAvailableListener
                captureTrace.callbacks++
                val img = try { source.acquireLatestImage() } catch (_: IllegalStateException) {
                    captureTrace.readerErrors++
                    return@setOnImageAvailableListener
                }
                if (img == null) {
                    captureTrace.empty++
                    return@setOnImageAvailableListener
                }
                try {
                    val now = System.currentTimeMillis()
                    val receivedAt = SystemClock.elapsedRealtime()
                    captureTrace.images++
                    captureTrace.lastImageAt = receivedAt
                    if (img.timestamp <= 0L || img.timestamp <= lastImageTimestamp) {
                        captureTrace.invalidTimestamp++
                        return@setOnImageAvailableListener
                    }
                    lastImageTimestamp = img.timestamp
                    // Two stable observations can now fit within ~500ms when
                    // the user selects the shortest interval.
                    val framePeriodMs = if (autoCombat.running &&
                        autoCombat.configuredSettings().tapIntervalMs <= 1000L)
                        250L else 750L
                    if (receivedAt - lastFrame >= framePeriodMs) {
                        lastFrame = receivedAt
                        val accessibility = TestAccessibilityService.instance
                        val block = if (accessibility == null) ForegroundBlock.SERVICE
                            else accessibility.gameForegroundBlock()
                        if (block != null) {
                            captureTrace.recordBlock(block)
                            oneSnapshotSeenAt = 0
                            targetNames.clear()
                            targetTracker.reset()
                            if (autoCombat.running && sessionSawGame)
                                stopAutoCombat("Игра ушла с экрана. Для продолжения нажми СТАРТ ещё раз.")
                            return@setOnImageAvailableListener
                        }
                        captureTrace.gameFrames++
                        if (oneSnapshotUntil > receivedAt) {
                            if (autoCombat.running || getSharedPreferences("diagnostics",MODE_PRIVATE)
                                    .contains("testTapAction")) {
                                cancelOneSnapshot("Ручной PNG отменён из-за запуска касаний")
                            } else if (oneSnapshotSeenAt != 0L &&
                                receivedAt - oneSnapshotSeenAt in 600L..1_800L &&
                                TestAccessibilityService.instance?.isGameForeground() == true) {
                                cancelOneSnapshot()
                                saveSnapshot(img,"Ручной PNG: ${img.width}×${img.height} · без касаний",now)
                                snapshotSaved = true
                                return@setOnImageAvailableListener
                            } else {
                                oneSnapshotSeenAt = receivedAt
                            }
                        }
                        if (autoCombat.running && inputAuthorizedFor(sessionGame)) {
                            sessionSawGame = true
                            lastGameFrameAt = receivedAt
                        }
                        expireArmedTapIfNeeded()
                        autoCombat.timeCheck(SystemClock.elapsedRealtime())
                        val vision = ScreenVision.inspect(img)
                        if (vision.death != null) {
                            captureTrace.deathFrames++
                            handleDeath(vision.death,img.width,img.height,receivedAt)
                            return@setOnImageAvailableListener
                        }
                        if (firstDeathAt >= 0) {
                            stopAutoCombat("Окно смерти исчезло до подтверждения; касаний нет.")
                            return@setOnImageAvailableListener
                        }
                        val plane = img.planes[0]
                        val buf = plane.buffer
                        fun pale(xx:Int, yy:Int):Boolean {
                            val i=yy.toLong()*plane.rowStride+xx.toLong()*plane.pixelStride
                            if(i<0 || i+2>=buf.limit()) return false
                            val k=i.toInt()
                            val r=buf.get(k).toInt() and 255
                            val g=buf.get(k+1).toInt() and 255
                            val bl=buf.get(k+2).toInt() and 255
                            return r>205 && g>205 && bl>205 && maxOf(r,g,bl)-minOf(r,g,bl)<12
                        }
                        val ownUi=listOf(0.25,0.45,0.65,0.85).count {
                            pale((img.width*0.5).toInt(),(img.height*it).toInt())
                        }>=3
                        if(ownUi) {
                            captureTrace.uiFrames++
                            targetNames.clear()
                            autoCombat.onOwnUi(SystemClock.elapsedRealtime())
                            persistAutoStatus(SystemClock.elapsedRealtime())
                            skippedUiFrames++
                            val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
                            if (prefs.contains("testTapAction")) prefs.edit()
                                .putString("testTapBlockedReason",
                                    "На экране Hawkeye — переключитесь в L2Meta")
                                .apply()
                        } else {
                        if (!vision.gameHud) {
                            captureTrace.hudRejected++
                            targetNames.clear()
                            autoCombat.onFrame(
                                SystemClock.elapsedRealtime(),false,false,false,
                                null,TargetAction.HUD_UNAVAILABLE
                            )
                            persistAutoStatus(SystemClock.elapsedRealtime())
                            val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
                            if (prefs.contains("testTapAction")) prefs.edit()
                                .putString("testTapBlockedReason",
                                    "Игровой HUD не найден на экране")
                                .apply()
                            rejectedFrames++
                            getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                                .putInt("rejectedFrames",rejectedFrames).apply()
                            return@setOnImageAvailableListener
                        }
                        captureTrace.hudFrames++
                        if (vision.controls != null) captureTrace.controlFrames++
                        if (!autoCombat.running && !getSharedPreferences("diagnostics",MODE_PRIVATE)
                                .contains("testTapAction") && receivedAt - mobScanAt >= 750L) {
                            mobScanAt = receivedAt
                            val candidates = ScreenVision.mobCandidates(img)
                            val text = if(candidates.isEmpty()) "Кандидаты не найдены"
                                else candidates.take(5).joinToString(
                                    prefix = "Кандидаты: ${candidates.size}. Метки: "
                                ) { c -> "(${c.levelX}, ${c.levelY})" }
                            getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                                .putString("visualMobScan",text).apply()
                        }
                        val o = vision.observation
                        val recognizedName = targetNames.observe(img, vision.targetPosition, vision.goldViewport)
                        val nameGate = TargetNamePolicy.decide(allowedNames, recognizedName, deniedNames)
                        if (skillCaptureUntil > 0L && getSharedPreferences("diagnostics",MODE_PRIVATE)
                                .contains("testTapAction")) skillCaptureUntil = 0L
                        if (skillCaptureUntil > receivedAt && !autoCombat.running &&
                            vision.controls != null && SystemClock.elapsedRealtime()-receivedAt <= 400L) {
                            skillCaptureUntil = 0L
                            saveSkillReference(img)
                        }
                        val decision = targetTracker.update(
                            gameHud = vision.gameHud,
                            panelVisible = o.targetVisible,
                            targetHp = o.targetHp
                        )
                        frames++
                        val impactResult = attackImpact.observe(
                            now, o.targetVisible, o.targetHp
                        )
                        if (impactResult != null) {
                            getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                                .putString("attackFeedback",impactResult).apply()
                        }
                        tryArmedSingleTap(vision, decision, img.width, img.height, receivedAt)
                        if (autoCombat.running && inputAuthorizedFor(sessionGame)) {
                            val skillPoints = SkillCalibration.ready(img,skillTemplates,vision.controls)
                            val step = autoCombat.onFrame(
                                SystemClock.elapsedRealtime(),
                                vision.gameHud, vision.controls != null,
                                o.targetVisible, o.targetHp, decision.action, nameGate, skillPoints.keys.filter { it < 5 }.toSet(),
                                frameAt = receivedAt, targetName = recognizedName, lootReady = 5 in skillPoints
                            )
                            if (step.tap != null)
                                dispatchAutoTap(step,skillPoints,vision,img.width,img.height,decision,receivedAt)
                        }
                        persistAutoStatus(SystemClock.elapsedRealtime())
                        val stateChanged = targetHistory.record(
                            frame = frames,
                            elapsedMs = now - startedAt,
                            decision = decision,
                            panelVisible = o.targetVisible
                        )
                        val message = "Кадр #$frames ${img.width}x${img.height} | " +
                            "Цель=${if(o.targetVisible) "выбрана" else "нет"} | " +
                            "HP цели=${o.targetHp?.toString() ?: "?"}% | " +
                            "Состояние=${decision.action} | " +
                            "${decision.recommendation} | ${vision.diagnostics}" +
                            " | nameOCR=${targetNames.status} nameGate=$nameGate"
                        if (diagnosticPngAllowed() && !failureSnapshotSaved &&
                            autoCombat.mode == CombatMode.PAUSED) {
                            failureSnapshotSaved = true
                            saveSnapshot(
                                img, message + " | АВТОБОЙ: " + autoCombat.status,
                                now, failure = true
                            )
                        }
                        if (diagnosticPngAllowed() && !snapshotSaved && now - startedAt >= 12000L &&
                            (decision.action == TargetAction.ATTACK ||
                                now - startedAt >= 25000L)) {
                            snapshotSaved = true
                            saveSnapshot(img, message, now)
                        }
                        getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                            .putString("last",message)
                            .putString("targetNameOCR",targetNames.status)
                            .putString("targetNameGate",nameGate.name)
                            .putLong("timestamp",now)
                            .putInt("skippedUiFrames",skippedUiFrames)
                            .putInt("rejectedFrames",rejectedFrames)
                            .apply()
                        if (stateChanged) {
                            getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                                .putString("transitionHistory",targetHistory.asText())
                                .apply()
                        }
                        }
                    }
                } catch (e: Exception) {
                    captureTrace.analysisErrors++
                    if (autoCombat.running) stopAutoCombat("Ошибка анализа кадра. Автобой остановлен.")
                    getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                        .putString("last","Ошибка анализа: ${e.javaClass.simpleName}: ${e.message}").apply()
                } finally { img.close() }
            },Handler(mainLooper))
            display = p.createVirtualDisplay("L2Observer",w,h,metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,r.surface,null,null)
                ?: error("Android не создал дисплей захвата")
            TestAccessibilityService.projectionDisplayId = display?.display?.displayId
            captureTrace.dimensions = "${w}×${h}"
            publishTrace(SystemClock.elapsedRealtime(),force=true)
            getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                .putBoolean("captureActive",true).apply()
            // Show floating START as soon as screen capture becomes active.
            persistAutoStatus(SystemClock.elapsedRealtime())
        } catch(e:Exception) {
            captureTrace.ended = "Ошибка запуска захвата: ${e.javaClass.simpleName}"
            publishTrace(SystemClock.elapsedRealtime(),force=true)
            getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                .putString("last","Ошибка запуска: ${e.javaClass.simpleName}: ${e.message}").apply()
            stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun stopAutoCombat(reason: String) {
        townGate.interrupt(townSessionId)
        firstDeathAt = -1L
        lastDeathAt = -1L
        townOptedIn = false
        getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
            .remove("testTapAction").remove("testTapDeadline").apply()
        autoCombat.stop(reason)
        persistAutoStatus(SystemClock.elapsedRealtime())
    }

    private fun handleDeath(e: DeathDialogDetector.Evidence,w: Int,h: Int,frameAt: Long) {
        targetNames.clear()
        targetTracker.reset()
        skillCaptureUntil = 0L
        val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        val status = when {
            e.deathDialog && e.townButton -> "Вы погибли: кнопка «В город» распознана"
            e.deathDialog -> "Вы погибли: «В город» не подтверждена"
            else -> "Признаки окна смерти: боевые касания заблокированы"
        }
        if (prefs.getString("deathStatus",null) != status || prefs.contains("testTapAction"))
            prefs.edit().putString("deathStatus",status)
                .remove("testTapAction").remove("testTapDeadline")
                .putString("testTapBlockedReason","Окно смерти: тест касания отменён")
                .putString("last",status)
                .apply()
        if (!autoCombat.running) return
        val now = SystemClock.elapsedRealtime()
        val point = e.townPoint
        if (!townOptedIn ||
            !e.deathDialog || !e.townButton || point == null ||
            e.viewport !in setOf("full","pillarbox") ||
            !inputAuthorizedFor(sessionGame) || !stopControlAvailable() ||
            rotation() != captureRotation || now-frameAt !in 0L..400L) {
            stopAutoCombat("Распознано окно смерти. «В город» не нажато.")
            return
        }
        if (firstDeathAt < 0) firstDeathAt = frameAt
        else if (frameAt-lastDeathAt !in 0L..1_500L ||
            frameAt-firstDeathAt > autoCombat.configuredSettings().tapIntervalMs+2_000L) {
            stopAutoCombat("Потеряно подтверждение окна смерти; «В город» не нажато.")
            return
        }
        lastDeathAt = frameAt
        if (!autoCombat.terminalGestureDue(now)) return
        val intent = townGate.observe(townSessionId,now,
            TownReturnGate.Frame(frameAt,true,point,w,h)) ?: return
        val real = android.graphics.Point()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as android.view.WindowManager)
            .defaultDisplay.getRealSize(real)
        val mapped = if(real.x==2000 && real.y==1200)
            TouchCoordinateMapper.map(intent.point,w,h,real.x,real.y) else null
        val service = TestAccessibilityService.instance
        val dispatchAt = SystemClock.elapsedRealtime()
        if (mapped == null || service == null || !inputAuthorizedFor(sessionGame) ||
            !service.isGameForeground() || !stopControlAvailable() ||
            rotation() != captureRotation || dispatchAt-frameAt !in 0L..400L ||
            !autoCombat.reserveTerminalGesture(dispatchAt)) {
            stopAutoCombat("«В город» не нажато: не подтверждены координаты или допуск касания.")
            return
        }
        val thisSession = townSessionId
        stopAutoCombat("После смерти автобой завершён. Одна попытка нажать «В город».")
        prefs.edit().putString("townResult","Проверяю результат одного касания «В город».").apply()
        if (SystemClock.elapsedRealtime()-frameAt !in 0L..400L) {
            prefs.edit().putString("townResult","Кадр устарел перед «В город»; касаний нет.").apply()
            return
        }
        service.tapGame(mapped.point.x.toFloat(),mapped.point.y.toFloat()) { ok ->
            if (townSessionId == thisSession)
                prefs.edit().putString("townResult",
                    if(ok) "Android выполнил касание «В город». Прибытие не проверено; автобой выключен."
                    else "Android не выполнил «В город». Повторных касаний нет.").apply()
        }
    }

    private fun persistAutoStatus(now: Long) {
        val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        val current = "${autoCombat.mode}: ${autoCombat.status}"
        if (projection != null && prefs.getBoolean("captureActive",false) &&
            prefs.getBoolean(PREF_GAME_INPUT,false)) {
            val shown = stopOverlay.show(autoCombat.running)
            if (!shown) prefs.edit().putString("overlayStatus",
                "Плавающие СТАРТ/СТОП недоступны; СТОП есть в уведомлении").apply()
        } else stopOverlay.hide()
        if (current != lastAutoStatus) {
            lastAutoStatus = current
            val entry = "t+${(now - startedAtElapsed).coerceAtLeast(0L)/1000}s " +
                current
            autoHistory.addLast(entry)
            while (autoHistory.size > 24) autoHistory.removeFirst()
        }
        val stats = autoCombat.statistics(now)
        val stamp = "$current|${autoCombat.running}|${stats}|${autoHistory.size}"
        if (stamp == lastWritten) return
        lastWritten = stamp
        prefs.edit()
            .putLong("autoElapsedSeconds",stats.elapsedSeconds)
            .putInt("autoTargetTaps",stats.targetTaps)
            .putInt("autoAttackTaps",stats.attackTaps)
            .putInt("autoSkillTaps",stats.skillTaps)
            .putInt("autoZeroHp",stats.zeroHpObservations)
            .putInt("autoLootTaps",stats.lootTaps)
            .putInt("autoSelections",stats.confirmedSelections)
            .putInt("autoDamageObservations",stats.damageObservations)
            .putInt("autoGestureLimit",stats.gestureLimit)
            .putBoolean("autoRunning",autoCombat.running)
            .putString("autoMode",autoCombat.mode.name)
            .putString("autoStatus",current)
            .putInt("autoGestures",autoCombat.sentGestures)
            .putInt("autoTargetsLost",autoCombat.targetsLost)
            .putString("autoHistory",autoHistory.joinToString("\n"))
            .apply()
    }

    private var startedAtElapsed = 0L

    /**
     * Auto gestures run only during a user-approved time-boxed session
     * (1..120 minutes, >=0.5 seconds between touches). The physical-display
     * coordinates come from the proven MediaProjection inverse transform.
     */
    private fun dispatchAutoTap(
        step: CombatStep, skillPoints: Map<Int,GameControlPoint>, vision: VisionResult,
        capturedWidth: Int, capturedHeight: Int, decision: TargetDecision, receivedAt: Long
    ) {
        val action = step.tap ?: return
        if (!autoCombat.running) return
        if (!inputAuthorizedFor(sessionGame) || rotation() != captureRotation || SystemClock.elapsedRealtime() - receivedAt !in 0L..400L) {
            stopAutoCombat("Игровое приложение или свежий кадр не подтверждены.")
            return
        }
        val controls = vision.controls ?: run {
            autoCombat.pause("координаты игровых кнопок отсутствуют")
            return
        }
        val point = when(action) {
            CombatTap.TARGET -> controls.target
            CombatTap.ATTACK -> controls.attack
            CombatTap.LOOT -> skillPoints[5] ?: run {
                autoCombat.pause("Образец кнопки подбора не подтверждён")
                return
            }
            CombatTap.SKILL -> step.skillSlot?.let(skillPoints::get) ?: run {
                autoCombat.pause("Образец кнопки навыка не подтверждён")
                return
            }
        }
        val real = android.graphics.Point()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as android.view.WindowManager)
            .defaultDisplay.getRealSize(real)
        if (vision.goldViewport != null && (real.x != 2000 || real.y != 1200)) {
            autoCombat.pause("физический размер экрана не совпадает с раскладкой KVADRA")
            return
        }
        val mapped = TouchCoordinateMapper.map(
            point,capturedWidth,capturedHeight,real.x,real.y
        ) ?: run {
            autoCombat.pause("невозможно пересчитать координаты кнопки $action")
            return
        }
        val service = TestAccessibilityService.instance ?: run {
            autoCombat.pause("служба специальных возможностей отключена")
            return
        }
        val hpBefore = decision.targetHp
        getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
            .putString("autoLastGesture",
                "$action image=(${point.x},${point.y}) " +
                    "touch=(${mapped.point.x},${mapped.point.y}) " +
                    "${mapped.describe()}")
            .apply()
        if (SystemClock.elapsedRealtime()-receivedAt !in 0L..400L) {
            stopAutoCombat("Кадр устарел перед касанием.")
            return
        }
        service.tapGame(mapped.point.x.toFloat(),mapped.point.y.toFloat()) { ok ->
            Handler(mainLooper).post {
                autoCombat.onGestureResult(
                    SystemClock.elapsedRealtime(),action,ok,hpBefore,step.requestId
                )
                persistAutoStatus(SystemClock.elapsedRealtime())
            }
        }
    }

    /** Timeout must be handled even when the UI is not recognized as the game. */
    private fun expireArmedTapIfNeeded() {
        val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        val action = prefs.getString("testTapAction",null) ?: return
        val deadline = prefs.getLong("testTapDeadline",0L)
        if (SystemClock.elapsedRealtime() < deadline) return
        val reason = prefs.getString(
            "testTapBlockedReason","не удалось подтвердить игровой экран и кнопки"
        )
        prefs.edit().remove("testTapAction").remove("testTapDeadline")
            .putString("testTapStatus",
                "Тест $action завершён БЕЗ КАСАНИЯ: 30 секунд истекли; $reason")
            .apply()
    }

    /**
     * One-shot, explicitly armed by the user in MainActivity.
     * No autonomous tapping, coordinate fallback or repeat loop is allowed.
     * Requires a recognized game HUD AND both control-button shapes.
     */
    private fun tryArmedSingleTap(vision: VisionResult, decision: TargetDecision,
        capturedWidth: Int, capturedHeight: Int, receivedAt: Long) {
        if (autoCombat.mode != CombatMode.OFF || rotation() != captureRotation ||
            !inputAuthorizedFor(GameAppSelector.selected(this))) return
        val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        val action = prefs.getString("testTapAction",null) ?: return
        val elapsed = SystemClock.elapsedRealtime()
        val deadline = prefs.getLong("testTapDeadline",0L)
        if (deadline <= elapsed) {
            val lastReason = prefs.getString("testTapBlockedReason","Не выполнены условия") 
            prefs.edit().remove("testTapAction").remove("testTapDeadline")
                .putString("testTapStatus","Тест не выполнен: время истекло. " + lastReason).apply()
            return
        }
        val eligibility = ManualTapPolicy.check(
            action, vision.gameHud, vision.controls, decision
        )
        if (!eligibility.allowed) {
            // Always show why no touch was sent, including a missing control detector.
            val lastReason = prefs.getString("testTapBlockedReason",null)
            if (lastReason != eligibility.reason) prefs.edit()
                .putString("testTapBlockedReason",eligibility.reason).apply()
            return
        }
        if (elapsed - lastManualTapAt < 5000L) {
            prefs.edit().putString("testTapBlockedReason",
                "Защитная задержка между ручными тестами").apply()
            return
        }
        val controls = vision.controls ?: return
        val service = TestAccessibilityService.instance ?: run {
            prefs.edit().remove("testTapAction").remove("testTapDeadline")
                .putString("testTapStatus","AccessibilityService выключена; касаний не было")
                .putString("testTapBlockedReason","Служба специальных возможностей выключена")
                .apply()
            return
        }
        val coordinate = if (action == "TARGET") controls.target else controls.attack

        // GestureDescription coordinates are in PHYSICAL display pixels, but
        // MediaProjection was created with resources.displayMetrics (2000x1110).
        // On this 2000x1200 tablet, projection is pillarboxed by 75px and
        // scaled by 0.925. Map back to the actual display before dispatch.
        val real = android.graphics.Point()
        val windowManager = getSystemService(WINDOW_SERVICE) as android.view.WindowManager
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealSize(real)
        if (vision.goldViewport != null && (real.x != 2000 || real.y != 1200)) {
            prefs.edit().putString("testTapBlockedReason",
                "Физический размер экрана не совпадает с раскладкой KVADRA").apply()
            return
        }
        val mapping = TouchCoordinateMapper.map(
            coordinate, capturedWidth, capturedHeight, real.x, real.y
        )
        if (mapping == null) {
            prefs.edit().putString("testTapBlockedReason",
                "Нельзя пересчитать координаты: capture=${capturedWidth}x${capturedHeight}, " +
                    "экран=${real.x}x${real.y}, кнопка=(${coordinate.x},${coordinate.y})")
                .apply()
            return
        }
        val tapPoint = mapping.point
        val mappingInfo = mapping.describe() +
            ", image=(${coordinate.x},${coordinate.y}), " +
            "touch=(${tapPoint.x},${tapPoint.y})"

        // Commit before dispatch: if more frames arrive, the same request cannot tap twice.
        val cleared = prefs.edit()
            .remove("testTapAction").remove("testTapDeadline")
            .remove("testTapBlockedReason")
            .putString("testTapStatus","Однократный жест $action отправлен: " +
                mappingInfo + ", раскладка=${controls.layout}")
            .commit()
        if (!cleared) return
        val beforeTap = SystemClock.elapsedRealtime()
        if (beforeTap >= deadline || beforeTap-receivedAt !in 0L..400L) {
            prefs.edit().putString("testTapStatus","Кадр устарел; тестовое касание отменено.").apply()
            return
        }
        lastManualTapAt = beforeTap
        service.tapGame(tapPoint.x.toFloat(),tapPoint.y.toFloat()) { ok ->
            if (action == "ATTACK") {
                if (ok) {
                    attackImpact.start(decision.targetHp,System.currentTimeMillis())
                    prefs.edit().putString("attackFeedback",
                        "После жеста «Атака» наблюдаем HP цели: " +
                            "${decision.targetHp ?: "?"}% (до 20 секунд)").apply()
                } else {
                    prefs.edit().putString("attackFeedback",
                        "Android отменил жест «Атака»: наблюдение за уроном не запущено")
                        .apply()
                }
            }
            prefs.edit().putString(
                "testTapStatus",
                if (ok) "Android выполнил жест $action: " + mappingInfo +
                    ", раскладка=${controls.layout}. " +
                    "Реакцию игры необходимо проверить отдельно."
                else "Android отменил жест $action: " + mappingInfo +
                    "; повторного касания не будет"
            ).apply()
        }
    }

    private fun diagnosticPngAllowed(): Boolean = android.os.Build.VERSION.SDK_INT >= 29 &&
        getSharedPreferences("diagnostics",MODE_PRIVATE).getBoolean(PREF_DIAGNOSTIC_PNG,false)

    /** Saved only on explicit request, in private cache; never sent or exported. */
    private fun saveSkillReference(image: android.media.Image) {
        val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        val game = GameAppSelector.selected(this) ?: return
        if (TestAccessibilityService.instance?.isGameForeground() != true) return
        val finalFile = java.io.File(cacheDir,SkillCalibration.FILE)
        val pending = java.io.File(cacheDir,SkillCalibration.FILE + ".pending")
        prefs.edit().remove(SkillCalibration.CAPTURE_PACKAGE).apply()
        try {
            val w = image.width
            val h = image.height
            require(w in 480..5000 && h in 300..3000 && w > h && w.toLong()*h <= 10_000_000L)
            val plane = image.planes[0]
            val buffer = plane.buffer
            require(plane.pixelStride >= 3 && (h-1).toLong()*plane.rowStride+(w-1).toLong()*plane.pixelStride+2 < buffer.limit())
            val colors = IntArray(w*h)
            for (y in 0 until h) for (x in 0 until w) {
                val i = y*plane.rowStride+x*plane.pixelStride
                colors[y*w+x] = android.graphics.Color.rgb(buffer.get(i).toInt() and 255,
                    buffer.get(i+1).toInt() and 255,buffer.get(i+2).toInt() and 255)
            }
            val bmp = Bitmap.createBitmap(colors,w,h,Bitmap.Config.ARGB_8888)
            try {
                pending.outputStream().use { out -> check(bmp.compress(Bitmap.CompressFormat.PNG,100,out)) }
            } finally { bmp.recycle() }
            check(pending.renameTo(finalFile))
            prefs.edit().putString(SkillCalibration.CAPTURE_PACKAGE,game)
                .putString(SkillCalibration.CAPTURE_STATUS,"Кадр готов. Открой «Профиль навыков» и отметь кнопки.").apply()
        } catch (_:Exception) {
            prefs.edit().putString(SkillCalibration.CAPTURE_STATUS,"Не удалось сохранить кадр.").apply()
        } finally { pending.delete() }
    }

    private fun saveSnapshot(
        image: android.media.Image, diagnostic: String,
        capturedAt: Long, failure: Boolean = false
    ) {
        var bitmap: Bitmap? = null
        try {
            val plane = image.planes[0]
            val w = image.width
            val h = image.height
            val stride = plane.rowStride
            val pixelStride = plane.pixelStride
            val bytes = IntArray(w * h)
            val buffer = plane.buffer
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val i = y * stride + x * pixelStride
                    val r = buffer.get(i).toInt() and 255
                    val g = buffer.get(i+1).toInt() and 255
                    val b = buffer.get(i+2).toInt() and 255
                    bytes[y*w+x] = android.graphics.Color.rgb(r,g,b)
                }
            }
            bitmap = Bitmap.createBitmap(bytes,w,h,Bitmap.Config.ARGB_8888)
            val fileName = if (failure) "L2Meta_failure_${capturedAt}.png"
                else "L2Meta_capture_${capturedAt}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME,fileName)
                put(MediaStore.Images.Media.MIME_TYPE,"image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/L2KVADRA")
                put(MediaStore.Images.Media.IS_PENDING,1)
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)
                ?: throw IllegalStateException("MediaStore insert failed")
            try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG,100,out)) throw IllegalStateException("PNG encode failed")
                } ?: throw IllegalStateException("Cannot open image output")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING,0)
                check(contentResolver.update(uri,values,null,null) == 1) { "Не удалось опубликовать PNG в галерее" }
                getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                    .putString(
                        if (failure) "failureSnapshot" else "snapshot",
                        "Сохранён PNG: Pictures/L2KVADRA/$fileName"
                    )
                    .putString(
                        if (failure) "failureSnapshotFrame" else "snapshotFrame",
                        diagnostic
                    )
                    .putLong(if (failure) "failureTime" else "snapshotTime",capturedAt)
                    .apply()
            } catch(e:Exception) {
                contentResolver.delete(uri,null,null)
                throw e
            }
        } catch(e:Exception) {
            getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
                .putString(
                    if (failure) "failureSnapshot" else "snapshot",
                    "Ошибка PNG: ${e.javaClass.simpleName}: ${e.message}"
                ).apply()
        } finally { bitmap?.recycle() }
    }
    override fun onDestroy() {
        if (captureTrace.ended == null) captureTrace.ended = "Захват остановлен"
        publishTrace(SystemClock.elapsedRealtime(),force=true)
        cancelOneSnapshot("Захват остановлен; PNG не снят")
        watch.removeCallbacks(watchdog)
        TestAccessibilityService.projectionDisplayId = null
        stopAutoCombat("Захват остановлен — автобой выключен")
        if (::stopOverlay.isInitialized) stopOverlay.hide()
        targetNames.close()
        getSharedPreferences("diagnostics",MODE_PRIVATE).edit()
            .remove("testTapAction").remove("testTapDeadline")
            .putBoolean("captureActive",false).apply()
        if (!stopping) {
            stopping = true
            reader?.setOnImageAvailableListener(null,null)
            display?.release()
            reader?.close()
            projection?.stop()
        }
        super.onDestroy()
    }
}
