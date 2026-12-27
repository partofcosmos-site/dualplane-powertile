package com.dualplane.powertile

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.provider.Settings
import android.view.InputDevice

enum class SPenMode(val prefVal: String, val shortLabel: String) {
    AUTO("auto", "Auto"),
    WRITE_ON("write_on", "Write ON"),
    TYPE_LOCK("type_lock", "Type Lock");

    companion object {
        fun fromPref(v: String?): SPenMode = values().firstOrNull { it.prefVal == v } ?: AUTO
    }
}

object SPenKeyboardArbiter {
    private const val PREF_NAME = "powertile_spen_arbiter"
    private const val KEY_MODE = "spen_arbiter_mode"

    fun getMode(context: Context): SPenMode {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return SPenMode.fromPref(sp.getString(KEY_MODE, SPenMode.AUTO.prefVal))
    }

    fun isAutoMode(context: Context): Boolean = getMode(context) == SPenMode.AUTO

    fun setMode(context: Context, mode: SPenMode) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.prefVal)
            .apply()
        reconcile(context)
    }

    fun cycleMode(context: Context): SPenMode {
        val next = when (getMode(context)) {
            SPenMode.AUTO -> SPenMode.WRITE_ON
            SPenMode.WRITE_ON -> SPenMode.TYPE_LOCK
            SPenMode.TYPE_LOCK -> SPenMode.AUTO
        }
        setMode(context, next)
        return next
    }

    fun hasExternalAlphabeticKeyboard(context: Context): Boolean {
        val im = context.getSystemService(InputManager::class.java) ?: return false
        for (id in im.inputDeviceIds) {
            val dev = im.getInputDevice(id) ?: continue
            val isExtKb = dev.isExternal &&
                !dev.isVirtual &&
                (dev.sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD &&
                dev.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
            if (isExtKb) return true
        }
        return false
    }

    fun isStylusHandwritingOn(context: Context): Boolean {
        return runCatching {
            Settings.Secure.getInt(context.contentResolver, "stylus_handwriting_enabled", 1) == 1
        }.getOrDefault(true)
    }

    fun hasWriteSecureSettings(context: Context): Boolean {
        return context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun reconcile(context: Context): Boolean {
        if (!hasWriteSecureSettings(context)) return false
        val mode = getMode(context)
        val extKb = hasExternalAlphabeticKeyboard(context)
        val desiredHandwriting = when (mode) {
            SPenMode.AUTO -> if (extKb) 0 else 1
            SPenMode.WRITE_ON -> 1
            SPenMode.TYPE_LOCK -> 0
        }
        val cr = context.contentResolver
        val curHandwriting = runCatching {
            Settings.Secure.getInt(cr, "stylus_handwriting_enabled", -1)
        }.getOrDefault(-1)
        val curShowIme = runCatching {
            Settings.Secure.getInt(cr, "show_ime_with_hard_keyboard", -1)
        }.getOrDefault(-1)

        var changed = false
        if (curHandwriting != desiredHandwriting) {
            runCatching {
                Settings.Secure.putInt(cr, "stylus_handwriting_enabled", desiredHandwriting)
                changed = true
            }
        }
        if (curShowIme != 1) {
            runCatching {
                Settings.Secure.putInt(cr, "show_ime_with_hard_keyboard", 1)
                changed = true
            }
        }
        if (changed) {
            PowerEngine.log(
                context,
                "SPEN-ARBITER mode=${mode.shortLabel} extKb=$extKb -> handwriting=$desiredHandwriting showIme=1"
            )
        }
        return changed
    }
}
