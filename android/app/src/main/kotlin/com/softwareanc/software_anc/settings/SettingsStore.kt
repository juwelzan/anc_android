package com.softwareanc.software_anc.settings

import android.content.Context
import android.provider.Settings
import com.softwareanc.audiocore.engine.SettingsCodec
import com.softwareanc.audiocore.engine.SmartSettings
import java.util.UUID

/** Permanent storage. Everything stays on the phone and is excluded from backups. */
class SettingsStore(private val context: Context) {
    private val settingsFile = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val runtimeFile = context.getSharedPreferences("runtime", Context.MODE_PRIVATE)

    fun load(): SmartSettings =
        SettingsCodec.decode(settingsFile.all.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap())

    fun save(settings: SmartSettings) {
        settingsFile.edit().clear().apply { SettingsCodec.encode(settings).forEach { (key, value) -> putString(key, value) } }.apply()
    }

    /** Makes stored device identifiers meaningless outside this installation. */
    val salt: String = runtimeFile.getString(SALT, null)
        ?: UUID.randomUUID().toString().also { runtimeFile.edit().putString(SALT, it).apply() }

    private val bootCount: Int get() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** The user has opened the app or used one of its controls since the phone was started. */
    var armed: Boolean
        get() = runtimeFile.getInt(ARMED_BOOT, -1) == bootCount
        set(value) = runtimeFile.edit().putInt(ARMED_BOOT, if (value) bootCount else -1).apply()

    /** Key of the headphones in use. Survives the end of the process, which is its purpose. */
    var runningSession: String?
        get() = runtimeFile.getString(SESSION, null).takeIf { runtimeFile.getInt(SESSION_BOOT, -1) == bootCount }
        set(value) = runtimeFile.edit().putString(SESSION, value).putInt(SESSION_BOOT, bootCount).apply()

    var onboardingDone: Boolean
        get() = runtimeFile.getBoolean(ONBOARDING, false)
        set(value) = runtimeFile.edit().putBoolean(ONBOARDING, value).apply()

    /** Position of the floating control as a share of the free space, for portrait and landscape. */
    fun capsulePosition(landscape: Boolean): Pair<Float, Float>? {
        val name = if (landscape) CAPSULE_LANDSCAPE else CAPSULE_PORTRAIT
        if (!runtimeFile.contains("$name.x")) return null
        return runtimeFile.getFloat("$name.x", 0.5f).coerceIn(0f, 1f) to runtimeFile.getFloat("$name.y", 0f).coerceIn(0f, 1f)
    }

    fun saveCapsulePosition(landscape: Boolean, x: Float, y: Float) {
        val name = if (landscape) CAPSULE_LANDSCAPE else CAPSULE_PORTRAIT
        runtimeFile.edit().putFloat("$name.x", x).putFloat("$name.y", y).apply()
    }

    fun resetCapsulePosition() {
        runtimeFile.edit().apply {
            for (name in listOf(CAPSULE_LANDSCAPE, CAPSULE_PORTRAIT)) remove("$name.x").remove("$name.y")
        }.apply()
    }

    private companion object {
        const val SALT = "salt"
        const val ARMED_BOOT = "armedBoot"
        const val SESSION = "session"
        const val SESSION_BOOT = "sessionBoot"
        const val ONBOARDING = "onboardingDone"
        const val CAPSULE_LANDSCAPE = "capsule.landscape"
        const val CAPSULE_PORTRAIT = "capsule.portrait"
    }
}
