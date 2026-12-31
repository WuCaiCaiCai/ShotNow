package com.shotnow.settings

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import com.shotnow.capture.ShotAccessibilityService

/**
 * Writes accessibility settings when the app holds WRITE_SECURE_SETTINGS.
 * That permission has to be granted once through ADB:
 *
 * adb shell pm grant com.shotnow android.permission.WRITE_SECURE_SETTINGS
 */
object AccessibilityRepair {

    private const val TAG = "ShotNow"

    fun targetComponent(context: Context): ComponentName =
        ComponentName(context, ShotAccessibilityService::class.java)

    fun serviceComponent(context: Context): String =
        targetComponent(context).flattenToString()

    fun hasWritePermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private fun matchesTarget(entry: String, target: ComponentName): Boolean {
        val parsed = ComponentName.unflattenFromString(entry)
        if (parsed != null) return parsed == target
        return entry.equals(target.flattenToString(), ignoreCase = true) ||
            entry.equals(target.flattenToShortString(), ignoreCase = true)
    }

    fun enabledServices(context: Context): List<String> {
        val raw = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return emptyList()
        return raw.split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "null" }
    }

    fun isServiceRegistered(context: Context): Boolean {
        val target = targetComponent(context)
        return enabledServices(context).any { matchesTarget(it, target) }
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        return Settings.Secure.getInt(
            context.contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            0,
        ) == 1
    }

    fun isReady(context: Context): Boolean =
        isAccessibilityEnabled(context) && isServiceRegistered(context)

    /**
     * Makes sure our service is in the enabled list and the global switch is on.
     * Other accessibility services are preserved.
     */
    fun ensureEnabled(context: Context): Boolean {
        if (!hasWritePermission(context)) return false
        return try {
            val resolver = context.contentResolver
            val target = targetComponent(context)
            val component = target.flattenToString()
            val services = enabledServices(context)
                .filterNot { matchesTarget(it, target) }
                .toMutableList()
            services.add(component)
            Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                services.joinToString(":"),
            )
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "ensure accessibility failed", t)
            false
        }
    }

    /**
     * Removes only ShotNow's accessibility service from ENABLED_ACCESSIBILITY_SERVICES
     * while preserving all other enabled services. On Android 14/15/16, removing and
     * re-adding the component is required to clear crashed-service state and force rebind.
     */
    fun removeService(context: Context): Boolean {
        if (!hasWritePermission(context)) return false
        return try {
            val resolver = context.contentResolver
            val target = targetComponent(context)
            val remaining = enabledServices(context)
                .filterNot { matchesTarget(it, target) }
            Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                remaining.joinToString(":"),
            )
            true
        } catch (t: Throwable) {
            Log.e(TAG, "remove accessibility service failed", t)
            false
        }
    }

    fun setGlobalEnabled(context: Context, enabled: Boolean): Boolean {
        if (!hasWritePermission(context)) return false
        return try {
            Settings.Secure.putInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                if (enabled) 1 else 0,
            )
            true
        } catch (t: Throwable) {
            Log.e(TAG, "toggle accessibility failed", t)
            false
        }
    }
}
