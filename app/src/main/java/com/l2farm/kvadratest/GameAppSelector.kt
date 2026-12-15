package com.l2farm.kvadratest

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.widget.Toast

/** Show launcher apps only on explicit request. No installed-app list is saved. */
object GameAppSelector {
    const val PREF_GAME_INPUT = "authorizedGameInput"
    const val PREF_DIAGNOSTIC_PNG = "saveDiagnosticPng"
    private const val PREFS = "diagnostics"
    private const val PACKAGE = "gamePackage"
    private const val INSTALL = "gameFirstInstall"
    private data class App(val label: String, val id: String, val game: Boolean)

    private fun userApp(info: ApplicationInfo): Boolean =
        info.enabled && info.flags and (ApplicationInfo.FLAG_SYSTEM or
            ApplicationInfo.FLAG_UPDATED_SYSTEM_APP or ApplicationInfo.FLAG_SUSPENDED) == 0

    @Suppress("DEPRECATION")
    private fun installation(context: Context, id: String): Long? {
        if (!GameForegroundPolicy.isCandidate(context.packageName, id)) return null
        return try {
            val info = context.packageManager.getPackageInfo(id, 0)
            if (info.applicationInfo?.let(::userApp) != true) null
            else info.firstInstallTime.takeIf { it > 0L }
        } catch (_: Exception) { null }
    }

    /** Updates keep the binding; reinstalling requires another confirmation. */
    fun selected(context: Context): String? {
        return try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val id = prefs.getString(PACKAGE, null) ?: return null
            val installed = installation(context, id) ?: return null
            id.takeIf { installed == prefs.getLong(INSTALL, 0L) }
        } catch (_: RuntimeException) { null }
    }

    /** Observation mode still checks focus but must not dispatch game input. */
    internal fun gameInputEnabled(context: Context): Boolean {
        return try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.getBoolean("captureActive", false) && prefs.getBoolean(PREF_GAME_INPUT, false)
        } catch (_: RuntimeException) { false }
    }

    @Suppress("DEPRECATION")
    private fun choices(activity: Activity, current: String?): List<App> {
        val pm = activity.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val results = try { pm.queryIntentActivities(launcher, 0) }
            catch (_: RuntimeException) { return emptyList() }
        return results.mapNotNull { result ->
            val item = result.activityInfo ?: return@mapNotNull null
            val info = item.applicationInfo ?: return@mapNotNull null
            val id = item.packageName ?: return@mapNotNull null
            if (!item.enabled || !item.exported || !userApp(info) ||
                !GameForegroundPolicy.isCandidate(activity.packageName, id)) return@mapNotNull null
            val name = try {
                result.loadLabel(pm).toString().filterNot {
                    it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
                }.trim().take(64).ifBlank { id }
            } catch (_: RuntimeException) { id }
            App(name, id, info.category == ApplicationInfo.CATEGORY_GAME ||
                name.contains("L2", ignoreCase = true) || name.contains("Lineage", ignoreCase = true))
        }.distinctBy { it.id }.sortedWith(
            compareByDescending<App> { it.id == current }
                .thenByDescending { it.game }.thenBy { it.label.lowercase() }.thenBy { it.id }
        )
    }

    fun show(activity: Activity, onChanged: () -> Unit = {}) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun notice(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
        fun busy(): Boolean {
            if (prefs.getBoolean("captureActive", false) || prefs.getBoolean("autoRunning", false)) {
                notice("Для смены игры сначала останови наблюдение.")
                return true
            }
            return false
        }
        if (busy()) return
        val current = selected(activity)
        fun save(id: String?, installed: Long = 0L) {
            val edit = prefs.edit()
            if (id == null || id != current) {
                // User consent is not portable across clients or reinstalls.
                edit.remove(PREF_GAME_INPUT).remove(PREF_DIAGNOSTIC_PNG)
                    .remove("testTapAction").remove("testTapDeadline").remove("testTapBlockedReason")
            }
            if (id == null) edit.remove(PACKAGE).remove(INSTALL)
            else edit.putString(PACKAGE, id).putLong(INSTALL, installed)
            edit.apply()
            onChanged()
        }
        val apps = choices(activity, current)
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Выбери игровой клиент L2Meta")
            .setNegativeButton("Отмена", null)
        if (prefs.contains(PACKAGE)) {
            dialog.setNeutralButton("Снять привязку") { _, _ ->
                if (!busy()) save(null)
            }
        }
        if (apps.isEmpty()) {
            dialog.setMessage("Нет доступных приложений. Проверь, установлен ли игровой клиент в этом профиле Android.")
        } else {
            val labels = apps.map { (if (it.id == current) "✓ " else "") + it.label + "\n" + it.id }
            dialog.setItems(labels.toTypedArray()) { _, index ->
                val app = apps[index]
                val installed = installation(activity, app.id)
                if (installed == null) {
                    notice("Клиент недоступен. Открой список заново.")
                    return@setItems
                }
                AlertDialog.Builder(activity)
                    .setTitle("Это клиент игры?")
                    .setMessage("${app.label}\n${app.id}\n\n" +
                        "Проверь название и пакет. После запуска Hawkeye будет проверять пакет " +
                        "активного окна перед анализом кадров и игровыми касаниями. " +
                        "При смене игры касания и сохранение PNG выключатся. " +
                        "Не выбирай браузер, мессенджер или другое приложение.")
                    .setPositiveButton("Привязать") { _, _ ->
                        if (!busy()) {
                            if (installation(activity, app.id) == installed) {
                                save(app.id, installed)
                            } else notice("Установка изменилась. Выбери игру заново.")
                        }
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
        }
        dialog.show()
    }
}
