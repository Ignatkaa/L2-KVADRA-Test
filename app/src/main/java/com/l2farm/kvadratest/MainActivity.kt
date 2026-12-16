package com.l2farm.kvadratest

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.media.projection.MediaProjectionConfig
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Hawkeye v1.6.2: keep the manual control tests AND their outcome above the
 * long diagnostic history, even on the Pretech 1102 landscape tablet.
 */
class MainActivity : Activity() {
    private lateinit var quickStatus: TextView
    private lateinit var details: TextView
    private lateinit var stats: TextView
    private lateinit var overlayPermission: Button
    private val requestCode = 100
    private val navy = Color.rgb(11, 20, 37)
    private val panel = Color.rgb(23, 37, 58)
    private val muted = Color.rgb(160, 184, 211)
    private val cyan = Color.rgb(30, 182, 202)
    private val pale = Color.rgb(235, 246, 251)

    private fun rounded(color: Int, border: Int = color, radius: Float = 15f) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius * resources.displayMetrics.density
            setStroke((resources.displayMetrics.density).toInt().coerceAtLeast(1), border)
        }

    private fun smallButton(row: LinearLayout, label: String, action: () -> Unit): Button {
        val isStop = label.startsWith("СТОП") || label == "ОСТАНОВИТЬ"
        val isStart = label.contains("ПУСК АВТОБОЯ")
        val btnColor = when {
            isStop -> Color.rgb(176, 48, 60)
            isStart -> cyan
            else -> Color.rgb(36, 61, 86)
        }
        val button = Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if(isStart) navy else Color.WHITE)
            background = rounded(btnColor)
            minHeight = (44f * resources.displayMetrics.density).toInt()
            setPadding(5,6,5,6)
            setOnClickListener { action() }
        }
        val margin = (3 * resources.displayMetrics.density).toInt()
        row.addView(button, LinearLayout.LayoutParams(0,
            (50 * resources.displayMetrics.density).toInt(), 1f).apply {
                setMargins(margin,margin,margin,margin)
            })
        return button
    }

    private fun newRow(parent: LinearLayout): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        parent.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT))
        return row
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = navy
        window.navigationBarColor = navy
        window.decorView.systemUiVisibility = 0
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(navy)
            val pad = (12 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad/2, pad, pad/2)
        }

        root.addView(TextView(this).apply {
            text = "HAWKEYE    /    L2 KVADRA  v2.6.1"
            setTextColor(pale)
            textSize = 23f
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "INTERLUDE  •  ${Build.MODEL}  •  API ${Build.VERSION.SDK_INT}  •  ЦЕЛЬ / АТАКА"
            setTextColor(muted)
            textSize = 11f
        })
        quickStatus = TextView(this).apply {
            textSize = 14f
            setTextColor(pale)
            setPadding(18, 12, 18, 12)
            background = rounded(panel,Color.rgb(43, 73, 100))
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            text = "Тест кнопок пока не запускался"
        }
        root.addView(quickStatus)
        stats = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(117, 224, 224))
            setPadding(8, 9, 8, 6)
        }
        root.addView(stats)

        // Keep observation and combat stop visible while settings scroll.
        val controlRow = newRow(root)
        smallButton(controlRow, "НАЧАТЬ НАБЛЮДЕНИЕ") {
            if (TestAccessibilityService.instance == null) {
                quickStatus.text = "Сначала включи Hawkeye Tablet в специальных возможностях."
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@smallButton
            }
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            if (GameAppSelector.selected(this) == null) {
                quickStatus.text = "Сначала выбери приложение игры в настройках."
                return@smallButton
            }
            val capture = if (Build.VERSION.SDK_INT >= 34)
                mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else mgr.createScreenCaptureIntent()
            startActivityForResult(capture, requestCode)
        }
        smallButton(controlRow, "ОБНОВИТЬ РЕЗУЛЬТАТ") { refresh() }
        smallButton(controlRow, "ОСТАНОВИТЬ") {
            startService(Intent(this, CaptureService::class.java)
                .setAction(CaptureService.ACTION_STOP))
            refresh()
        }

        val autoRow = newRow(root)
        smallButton(autoRow, "ПУСК АВТОБОЯ") { confirmAutoStart() }
        smallButton(autoRow, "СТОП АВТОБОЯ") { stopAutoCombat() }

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        val currentSettings = CombatSettings.safe(
            prefs.getInt("durationMinutes",3),prefs.getLong("tapIntervalMs",2000L)
        )
        val options = newRow(body)
        val density = resources.displayMetrics.density

        fun settingColumn(title: String, initialProgress: Int,
            maxProgress: Int, display: (Int) -> String, save: (Int) -> Unit) {
            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((6*density).toInt(),0,(6*density).toInt(),0)
            }
            val heading = TextView(this).apply {
                text = title
                setTextColor(muted)
                textSize = 11f
            }
            val value = TextView(this).apply {
                setTextColor(Color.rgb(117,224,224))
                typeface = Typeface.DEFAULT_BOLD
                textSize = 16f
                text = display(initialProgress)
            }
            val bar = android.widget.SeekBar(this).apply {
                max = maxProgress
                progress = initialProgress
            }
            bar.setOnSeekBarChangeListener(object: android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
                override fun onProgressChanged(seekBar: android.widget.SeekBar?,
                    progress: Int, fromUser: Boolean) {
                    value.text = display(progress)
                    if (fromUser) save(progress)
                }
            })
            column.addView(heading)
            column.addView(value)
            column.addView(bar)
            options.addView(column,LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        }
        settingColumn(
            "ДЛИТЕЛЬНОСТЬ · 1—120 МИН",
            currentSettings.durationMinutes - 1,119,
            { p -> "${p+1} мин" },
            { p -> prefs.edit().putInt("durationMinutes",p+1).apply() }
        )
        settingColumn(
            "ИНТЕРВАЛ · 0,5—10 СЕК",
            ((currentSettings.tapIntervalMs-500L)/500L).toInt(),19,
            { p -> "${(500L+p*500L)/1000L}," +
                (if ((500L+p*500L)%1000L==0L) "0" else "5") + " сек" },
            { p -> prefs.edit().putLong("tapIntervalMs",500L+p*500L).apply() }
        )

        val testRow = newRow(body)
        smallButton(testRow, "ОДНО КАСАНИЕ «СЛЕДУЮЩАЯ ЦЕЛЬ»") { armManualTap("TARGET") }
        smallButton(testRow, "ОДНО КАСАНИЕ «АТАКА»") { armManualTap("ATTACK") }
        smallButton(testRow, "ОТМЕНА ТЕСТА") { confirmCancellation() }

        val overlayRow = newRow(body)
        overlayPermission = smallButton(
            overlayRow, "РАЗРЕШИТЬ ПЛАВАЮЩИЕ СТАРТ / СТОП"
        ) {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")))
            } else Toast.makeText(this,"Плавающие СТАРТ / СТОП уже разрешены",
                Toast.LENGTH_SHORT).show()
        }
        smallButton(overlayRow, "ФИЛЬТР МОБОВ / OCR") { editTargetNames() }
        val modeRow = newRow(body)
        smallButton(modeRow,"ПРИЛОЖЕНИЕ И РЕЖИМ") { editGameMode() }
        smallButton(modeRow,"ПРОФИЛЬ НАВЫКОВ") { editSkills() }
        smallButton(modeRow,"СНЯТЬ ОДИН PNG") {
            val message = when {
                Build.VERSION.SDK_INT < 29 -> "Сохранение PNG доступно начиная с Android 10."
                !prefs.getBoolean("captureActive",false) || prefs.getBoolean("autoRunning",false) ||
                    prefs.contains("testTapAction") -> "Включи наблюдение без автобоя и без теста касания."
                GameAppSelector.selected(this) == null || TestAccessibilityService.instance == null ->
                    "Выбери приложение игры и включи службу спецвозможностей Hawkeye."
                else -> {
                    startService(Intent(this,CaptureService::class.java).setAction(CaptureService.ACTION_SNAPSHOT))
                    "Переключись в игру за 20 секунд. Сохранится один кадр, без касаний."
                }
            }
            quickStatus.text = message
        }
        body.addView(TextView(this).apply {
            text = "ПЛАВАЮЩЕЕ УПРАВЛЕНИЕ: СТАРТ без перехода в Hawkeye, " +
                "СТОП во время фарма. При потере распознавания — защитная пауза."
            setTextColor(muted)
            textSize = 11f
            setPadding(4, 5, 4, 5)
        })
        body.addView(TextView(this).apply {
            text = "ОДИНОЧНЫЙ ТЕСТ: для «Атака» нужна подтверждённая живая цель."
            setTextColor(muted)
            textSize = 11f
            setPadding(4, 4, 4, 6)
        })

        details = TextView(this).apply {
            textSize = 13f
            setTextColor(pale)
            setPadding(16, 14, 16, 16)
        }
        body.addView(details)

        val extraRow = newRow(body)
        smallButton(extraRow, "СПЕЦВОЗМОЖНОСТИ") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        smallButton(extraRow, "КОПИРОВАТЬ ИСТОРИЮ ЦЕЛИ") {
            val history = getSharedPreferences("diagnostics", MODE_PRIVATE)
                .getString("transitionHistory", "Переходов пока нет")
                ?: "Переходов пока нет"
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("L2 target history", history))
            Toast.makeText(this, "История скопирована", Toast.LENGTH_SHORT).show()
        }
        smallButton(extraRow, "ТЕСТ КАСАНИЯ В ПРИЛОЖЕНИИ") {
            val service = TestAccessibilityService.instance
            if (service == null) {
                quickStatus.text = "Служба специальных возможностей выключена"
            } else {
                val position = IntArray(2)
                quickStatus.getLocationOnScreen(position)
                service.tap(
                    position[0] + quickStatus.width / 2f,
                    position[1] + quickStatus.height / 2f
                ) { ok ->
                    runOnUiThread {
                        quickStatus.text = if (ok) "Жест в приложении выполнен"
                            else "Жест в приложении отменён"
                    }
                }
            }
        }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        refresh()
    }

    private fun editTargetNames() {
        val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32,8,32,8)
        }
        fun field(title: String, key: String): android.widget.EditText {
            fields.addView(TextView(this@MainActivity).apply { text = title })
            val entry = android.widget.EditText(this@MainActivity).apply {
                hint = "Ol Mahum Recruit, Hot Springs Yeti"
                setText(prefs.getString(key,""))
                maxLines = 4
            }
            fields.addView(entry)
            return entry
        }
        val allow = field("Бить только (пусто: все, кроме исключений)","allowedTargetNames")
        val deny = field("Исключить (имеет приоритет)","deniedTargetNames")
        AlertDialog.Builder(this)
            .setTitle("Фильтр названий целей")
            .setMessage("Точные английские имена через запятую или с новой строки. " +
                "Если задан фильтр, неизвестное имя блокирует атаку. Новый список применяется со следующего старта.")
            .setView(fields)
            .setPositiveButton("Сохранить") { _,_ ->
                prefs.edit().putString("allowedTargetNames",allow.text.toString())
                    .putString("deniedTargetNames",deny.text.toString()).apply()
                refresh()
            }
            .setNegativeButton("Отмена",null).show()
    }

    private fun editGameMode() {
        val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        val canTap = prefs.getBoolean(CaptureService.PREF_GAME_INPUT,false)
        val savePng = prefs.getBoolean(CaptureService.PREF_DIAGNOSTIC_PNG,false)
        val options = arrayOf("Выбрать приложение игры",
            if (canTap) "Перейти в режим наблюдения без касаний" else "Разрешить касания на тестовом стенде",
            if (savePng) "Не сохранять диагностические PNG" else "Сохранять диагностические PNG в галерею",
            "Настроить уведомление «Стоп боя»","Открыть специальные возможности")
        AlertDialog.Builder(this)
            .setTitle("Приложение и режим")
            .setItems(options) { _, choice ->
                when (choice) {
                    0 -> GameAppSelector.show(this) { refresh() }
                    1 -> {
                        if (GameAppSelector.selected(this) == null) {
                            quickStatus.text = "Сначала выбери приложение игры."
                            return@setItems
                        }
                        if (canTap) {
                            prefs.edit().putBoolean(CaptureService.PREF_GAME_INPUT,false)
                                .remove("testTapAction").remove("testTapDeadline").apply()
                            if (prefs.getBoolean("captureActive",false)) stopAutoCombat()
                            refresh()
                        } else {
                            AlertDialog.Builder(this)
                                .setTitle("Только разрешённая среда")
                                .setMessage("Включай касания только в своей тестовой среде или там, " +
                                    "где оператор игры явно разрешил автоматизацию. На мирах L2Meta, " +
                                    "где запрещены сторонние программы, оставь наблюдение без касаний.")
                                .setPositiveButton("Разрешаю для стенда") { _,_ ->
                                    prefs.edit().putBoolean(CaptureService.PREF_GAME_INPUT,true).apply()
                                    refresh()
                                }.setNegativeButton("Отмена",null).show()
                        }
                    }
                    2 -> {
                        prefs.edit().putBoolean(CaptureService.PREF_DIAGNOSTIC_PNG,!savePng).apply()
                        Toast.makeText(this,if (savePng) "Автосохранение выключено" else "PNG будут сохранены локально в галерею",Toast.LENGTH_SHORT).show()
                    }
                    4 -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    3 -> {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),104)
                        } else {
                            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
                        }
                    }
                }
            }.setNegativeButton("Закрыть",null).show()
    }

    private fun editSkills() {
        val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        val game = GameAppSelector.selected(this) ?: run {
            quickStatus.text = "Сначала выбери приложение игры."; return
        }
        val existing = CombatProfile.parse(prefs.getString("combatSkills","").orEmpty()).encode()
        val picked = IntArray(5) { if (SkillTemplate.parse(prefs.getString(SkillCalibration.key(game,it+1),null)) == null) 0 else 1 }
        val items = arrayOf("Снять новый приватный кадр", "Порядок и интервалы: ${existing.ifBlank { "только обычная атака" }}",
            *Array(4) { i -> "Навык ${i+1}: ${if(picked[i] != 0) "образец сохранён" else "не настроен"}" },
            "Подбор: ${if(picked[4]!=0) "образец сохранён" else "выключен"}",
            "Удалить кадр калибровки")
        AlertDialog.Builder(this)
            .setTitle("Навыки Hawkeye")
            .setItems(items) { _, i ->
                when (i) {
                    0 -> if (!prefs.getBoolean("captureActive",false) || prefs.getBoolean("autoRunning",false)) {
                        quickStatus.text = "Останови автобой и включи наблюдение перед калибровкой."
                    } else {
                        startService(Intent(this,CaptureService::class.java).setAction(CaptureService.ACTION_SKILL_REFERENCE))
                        quickStatus.text = "Открой игру на 25 секунд. Дождись, пока кнопки навыков будут готовы."
                    }
                    1 -> {
                        val input = android.widget.EditText(this).apply {
                            setText(existing)
                            hint = "2:12,1:8"
                            setSingleLine()
                        }
                        val d = AlertDialog.Builder(this).setTitle("Порядок и интервалы")
                            .setMessage("Формат слот:секунды, например 2:12,1:8. Слева самый приоритетный, " +
                                "слоты 1–4, 1–3600 секунд. Обычная атака всегда первой. " +
                                "Профиль применяется со следующего старта.")
                            .setView(input).setPositiveButton("Сохранить",null)
                            .setNegativeButton("Отмена",null).create()
                        d.show()
                        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                            val parsed = CombatProfile.parseOrNull(input.text.toString())
                            if (parsed == null) input.error = "Неверный формат или повтор слота"
                            else { prefs.edit().putString("combatSkills",parsed.encode()).apply(); d.dismiss() }
                        }
                    }
                    in 2..6 -> SkillCalibration.choosePoint(this,game,i-1) { quickStatus.text = it }
                    7 -> {
                        java.io.File(cacheDir,SkillCalibration.FILE).delete()
                        prefs.edit().remove(SkillCalibration.CAPTURE_PACKAGE)
                            .remove(SkillCalibration.CAPTURE_STATUS).apply()
                        quickStatus.text = "Кадр удалён. Сохранённые образцы кнопок остались."
                    }
                }
            }.setNegativeButton("Закрыть",null).show()
    }

    private fun confirmAutoStart() {
        val prefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        if (GameAppSelector.selected(this) == null || !prefs.getBoolean(CaptureService.PREF_GAME_INPUT,false)) {
            quickStatus.text = "Наблюдение не отправляет касания. Для разрешённого стенда открой «Приложение и режим»."
            return
        }
        if (!prefs.getBoolean("captureActive",false)) {
            quickStatus.text = "Сначала разреши захват экрана через «Начать наблюдение»"
            return
        }
        if (TestAccessibilityService.instance == null) {
            quickStatus.text = "Включи Hawkeye Tablet в специальных возможностях"
            return
        }
        val settings = CombatSettings.safe(
            prefs.getInt("durationMinutes",3),prefs.getLong("tapIntervalMs",2000L)
        )
        val allowTown = android.widget.CheckBox(this).apply {
            text = "После смерти: один раз «В город», затем стоп"
            isChecked = false
        }
        AlertDialog.Builder(this)
            .setTitle("Запустить Hawkeye?")
            .setMessage(
                "Продолжительность: ${settings.durationMinutes} мин. " +
                "Интервал касаний: ${settings.tapIntervalMs / 1000.0} сек. " +
                "Расчётный предел жестов: ${settings.maxGestures} (по времени и интервалу). " +
                "Число попыток найти цель не ограничено. " +
                "Фильтр: ${prefs.getString("allowedTargetNames","").orEmpty().ifBlank { "все цели" }}. " +
                "Исключения: ${prefs.getString("deniedTargetNames","").orEmpty().ifBlank { "нет" }}. " +
                "Настроенные навыки идут после обычной атаки и подтверждения урона. " +

                "При ошибках — защитная пауза. " +
                "СТОП — на экране, в уведомлении и поверх игры при разрешении."
            )
            .setView(allowTown)
            .setPositiveButton("ПУСК") { _,_ ->
                startService(Intent(this,CaptureService::class.java)
                    .setAction(CaptureService.ACTION_AUTO_START)
                    .putExtra(CaptureService.EXTRA_AUTO_TOWN,allowTown.isChecked))
                quickStatus.text = "Автобой запускается. Переключись в L2Meta."
            }
            .setNegativeButton("Отмена",null).show()
    }

    private fun stopAutoCombat() {
        startService(Intent(this,CaptureService::class.java)
            .setAction(CaptureService.ACTION_AUTO_STOP))
        quickStatus.text = "Команда СТОП АВТОБОЯ отправлена"
    }

    private fun confirmCancellation() {
        val prefs = getSharedPreferences("diagnostics", MODE_PRIVATE)
        if (!prefs.contains("testTapAction")) {
            quickStatus.text = "Нет активного теста: отменять нечего"
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Отменить тестовое касание?")
            .setMessage("Команда будет удалена. Никаких касаний после отмены не будет.")
            .setPositiveButton("Отменить тест") { _, _ ->
                prefs.edit().remove("testTapAction")
                    .remove("testTapDeadline")
                    .remove("testTapBlockedReason")
                    .putString("testTapStatus", "Тест касания отменён вручную")
                    .apply()
                refresh()
            }
            .setNegativeButton("Вернуться", null)
            .show()
    }

    private fun armManualTap(action: String) {
        val prefs = getSharedPreferences("diagnostics", MODE_PRIVATE)
        if (!prefs.getBoolean(CaptureService.PREF_GAME_INPUT,false) || GameAppSelector.selected(this) == null) {
            quickStatus.text = "Тест касания игры доступен только в явно разрешённом режиме."
            return
        }
        val mode = prefs.getString("autoMode","OFF")
        if (mode != "OFF") {
            quickStatus.text = "Для ручного теста сначала нажми «СТОП АВТОБОЯ»"
            return
        }
        if (!prefs.getBoolean("captureActive", false)) {
            quickStatus.text = "ЗАПРЕЩЕНО: сначала нажмите «Начать наблюдение»"
            return
        }
        if (TestAccessibilityService.instance == null) {
            quickStatus.text = "ЗАПРЕЩЕНО: включите службу специальных возможностей"
            return
        }
        val label = if (action == "TARGET") "Следующая цель" else "Атака"
        val editor = prefs.edit().remove("testTapBlockedReason")
        if (action == "ATTACK") editor.remove("attackFeedback")
        editor.putString("testTapAction", action)
            .putLong("testTapDeadline", SystemClock.elapsedRealtime() + 30000L)
            .putString("testTapStatus",
                "ЗАПРОШЕНО ОДНО касание «$label»: перейдите в L2Meta за 30 секунд")
            .apply()
        refresh()
    }

    private fun refresh() {
        val p = getSharedPreferences("diagnostics", MODE_PRIVATE)
        val testStatus = p.getString("testTapStatus", "Тест не запускался")
            ?: "Тест не запускался"
        val reason = p.getString("testTapBlockedReason", null)
        val capture = if (p.getBoolean("captureActive", false)) "Захват активен"
            else "Захват выключен"
        val armed = if (p.contains("testTapAction")) " · ОЖИДАЕТ КАСАНИЯ" else ""
        val attackFeedback = p.getString("attackFeedback",null)
        val autoStatus = p.getString("autoStatus","Автобой выключен")
        val autoGestures = p.getInt("autoGestures",0)
        val autoLost = p.getInt("autoTargetsLost",0)
        val maxGestures = p.getInt("autoGestureLimit",12)
        quickStatus.text = "$capture$armed\nАВТОБОЙ: $autoStatus" +
            "\nЖестов: $autoGestures/$maxGestures · потеряно панелей: $autoLost" +
            "\n$testStatus" +
            (if (reason != null) "\nПричина: $reason" else "") +
            (if (attackFeedback != null) "\nПроверка атаки: $attackFeedback" else "")

        stats.text = "ВРЕМЯ ${p.getLong("autoElapsedSeconds",0L)}с   |   " +
            "ЦЕЛИ ${p.getInt("autoSelections",0)}   |   " +
            "ПОИСК ${p.getInt("autoTargetTaps",0)}   |   " +
            "АТАКИ ${p.getInt("autoAttackTaps",0)}   |   " +
            "УРОН ${p.getInt("autoDamageObservations",0)}   |   " +
            "НАВЫКИ ${p.getInt("autoSkillTaps",0)}   |   " +
            "0% ${p.getInt("autoZeroHp",0)}   |   " +
            "ЛУТ ${p.getInt("autoLootTaps",0)}"
        if (::overlayPermission.isInitialized) overlayPermission.text =
            if(Settings.canDrawOverlays(this)) "ПЛАВАЮЩИЕ СТАРТ / СТОП: РАЗРЕШЕНЫ"
            else "РАЗРЕШИТЬ ПЛАВАЮЩИЕ СТАРТ / СТОП"
        val last = p.getString("last", "Кадров пока нет") ?: "Кадров пока нет"
        val saved = p.getString("snapshot", "PNG ещё не сохранён")
            ?: "PNG ещё не сохранён"
        val paired = p.getString("snapshotFrame", "Нет данных")
            ?: "Нет данных"
        val failurePng = p.getString("failureSnapshot", "Кадр сбоя ещё не записан")
            ?: "Кадр сбоя ещё не записан"
        val failureDiagnostic = p.getString("failureSnapshotFrame", "Нет данных")
            ?: "Нет данных"
        val history = p.getString("transitionHistory", "Переходов пока нет")
            ?: "Переходов пока нет"
        val autoHistory = p.getString("autoHistory","Нет событий") ?: "Нет событий"
        val lastAutoTap = p.getString("autoLastGesture","Нет") ?: "Нет"
        val modePrefs = getSharedPreferences("diagnostics",MODE_PRIVATE)
        val inputMode = if (modePrefs.getBoolean(CaptureService.PREF_GAME_INPUT,false))
            "Разрешённый стенд" else "Наблюдение без касаний"
        val chosenGame = GameAppSelector.selected(this) ?: "не выбрано"
        val reference = modePrefs.getString(SkillCalibration.CAPTURE_STATUS,"Кадр калибровки не снят")
        val trace = p.getString(CaptureService.CAPTURE_TRACE,"Наблюдение ещё не запускалось")
        details.text = "ДИАГНОСТИКА ЗАХВАТА\n$trace\n\n" +
            "ПРИЛОЖЕНИЕ: $chosenGame\nРЕЖИМ: $inputMode\nКАЛИБРОВКА: $reference\n\n" + "OCR ЦЕЛИ: ${p.getString("targetNameOCR","?")}\n" +
            "ФИЛЬТР (при новом запуске): ${p.getString("allowedTargetNames","").orEmpty().ifBlank { "все цели" }}\n" +
            "ИСКЛЮЧЕНИЯ: ${p.getString("deniedTargetNames","").orEmpty().ifBlank { "нет" }}\n" +
            "РУЧНОЙ ТЕСТ: $testStatus\n" +
            ((p.getString("townResult",null) ?: p.getString("deathStatus",null))
                ?.let { "ВОЗРОЖДЕНИЕ: $it\n" } ?: "") +
            (if (reason != null) "Причина: $reason\n" else "") +
            (if (attackFeedback != null) "Проверка атаки: $attackFeedback\n" else "") +
            "ВИЗУАЛЬНЫЙ ПОИСК · последнее наблюдение, без касаний\n" +
            (p.getString("visualMobScan","Нет данных") ?: "Нет данных") + "\n\n" +
            "ПОСЛЕДНИЙ КАДР\n$last\n" +
            "Пропущено UI: ${p.getInt("skippedUiFrames", 0)}, " +
            "отклонено HUD: ${p.getInt("rejectedFrames", 0)}\n\n" +
            "СОХРАНЁННЫЙ PNG\n$saved\n$paired\n\n" +
            "КАДР ПРИ ПАУЗЕ АВТОБОЯ\n$failurePng\n$failureDiagnostic\n\n" +
            "ИСТОРИЯ ЦЕЛИ\n$history\n\n" +
            "ИСТОРИЯ АВТОБОЯ\n$autoHistory\n" +
            "Последний жест: $lastAutoTap"
    }

    override fun onResume() {
        super.onResume()
        if (::quickStatus.isInitialized) refresh()
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == this.requestCode && resultCode == RESULT_OK && data != null) {
            startForegroundService(Intent(this, CaptureService::class.java)
                .putExtra(CaptureService.RESULT_CODE, resultCode)
                .putExtra(CaptureService.RESULT_DATA, data))
            quickStatus.text = "Наблюдение запускается — откройте L2Meta"
        } else {
            quickStatus.text = "Разрешение на захват экрана не предоставлено"
        }
    }
}
