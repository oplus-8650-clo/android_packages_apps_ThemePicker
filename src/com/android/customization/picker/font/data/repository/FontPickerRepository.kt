/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.customization.picker.font.data.repository

import android.content.Context
import android.content.om.OverlayInfo
import android.content.om.OverlayManager
import android.content.om.OverlayManagerTransaction
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Typeface
import android.os.Process
import android.provider.Settings
import android.util.Log
import com.android.customization.model.ResourceConstants.ANDROID_PACKAGE
import com.android.customization.model.ResourceConstants.CONFIG_BODY_FONT_FAMILY
import com.android.customization.model.ResourceConstants.CONFIG_HEADLINE_FONT_FAMILY
import com.android.customization.model.ResourceConstants.OVERLAY_CATEGORY_FONT
import com.android.customization.model.ResourceConstants.THEME_SETTING
import com.android.themepicker.R
import com.android.wallpaper.picker.di.modules.BackgroundDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.Collator
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Singleton
class FontPickerRepository
@Inject
constructor(
    @ApplicationContext private val context: Context,
    @BackgroundDispatcher private val backgroundDispatcher: CoroutineDispatcher,
) {
    data class FontOption(
        val packageName: String?,
        val label: String,
        val headline: Typeface,
        val body: Typeface,
    )

    data class FontOptions(val options: List<FontOption>, val appliedPackage: String?) {
        val appliedFont = options.firstOrNull { it.packageName == appliedPackage } ?: options.first()
    }

    private val overlayManager = context.getSystemService(OverlayManager::class.java)
    private val packageManager = context.packageManager
    private val applyMutex = Mutex()

    suspend fun loadOptions(): FontOptions =
        withContext(backgroundDispatcher) {
            val overlays =
                runCatching { overlayManager?.let(::getFontOverlays).orEmpty() }
                    .onFailure { Log.w(TAG, "Could not load font overlays", it) }
                    .getOrDefault(emptyList())
            val systemFonts = Typeface.getSystemFontMap()
            val collator = Collator.getInstance(context.resources.configuration.locales[0])
            val fonts =
                overlays.mapNotNull { loadFont(it.packageName, systemFonts) }.sortedWith { a, b ->
                    collator.compare(a.label, b.label)
                }
            // The ROM's default headline and body use the platform sans-serif family.
            val defaultFont =
                FontOption(
                    packageName = null,
                    label = context.getString(R.string.default_theme_title),
                    headline = Typeface.DEFAULT,
                    body = Typeface.DEFAULT,
                )
            FontOptions(
                listOf(defaultFont) + fonts,
                overlays.lastOrNull { it.isEnabled }?.packageName,
            )
        }

    suspend fun apply(font: FontOption): Boolean =
        withContext(backgroundDispatcher) {
            applyMutex.withLock {
                val manager = overlayManager ?: return@withLock false
                runCatching { applyFont(manager, font.packageName) }
                    .onFailure { Log.w(TAG, "Could not apply font overlay", it) }
                    .getOrDefault(false)
            }
        }

    private fun applyFont(manager: OverlayManager, packageName: String?): Boolean {
        val before = getFontOverlays(manager)
        if (packageName != null && before.none { it.packageName == packageName }) return false

        val enabledPackages = setOfNotNull(packageName)
        // The new theme service manages colors. OverlayManager applies and persists the font.
        setEnabledOverlays(manager, before, enabledPackages)

        // Keep the legacy SystemUI theme controller in sync, including across color changes.
        val persisted =
            runCatching { persistFont(packageName) }
                .onFailure { Log.w(TAG, "Could not persist font selection", it) }
                .getOrDefault(false)
        if (!persisted) {
            val previousPackages = before.filter { it.isEnabled }.map { it.packageName }.toSet()
            setEnabledOverlays(manager, getFontOverlays(manager), previousPackages)
        }
        return persisted
    }

    private fun persistFont(packageName: String?): Boolean {
        val resolver = context.contentResolver
        val current = Settings.Secure.getString(resolver, THEME_SETTING)
        val settings = JSONObject(current.orEmpty().ifBlank { "{}" })
        if (packageName == null) {
            if (!settings.has(OVERLAY_CATEGORY_FONT)) return true
            settings.remove(OVERLAY_CATEGORY_FONT)
        } else {
            if (packageName == settings.opt(OVERLAY_CATEGORY_FONT)) return true
            settings.put(OVERLAY_CATEGORY_FONT, packageName)
        }
        return Settings.Secure.putString(resolver, THEME_SETTING, settings.toString())
    }

    private fun setEnabledOverlays(
        manager: OverlayManager,
        overlays: List<OverlayInfo>,
        enabledPackages: Set<String>,
    ) {
        val changes = overlays.filter { it.isEnabled != (it.packageName in enabledPackages) }
        if (changes.isEmpty()) return
        val transaction = OverlayManagerTransaction.Builder()
        changes.forEach {
            transaction.setEnabled(it.overlayIdentifier, it.packageName in enabledPackages)
        }
        manager.commit(transaction.build())
    }

    private fun getFontOverlays(manager: OverlayManager): List<OverlayInfo> =
        manager.getOverlayInfosForTarget(ANDROID_PACKAGE, Process.myUserHandle()).filter {
            it.category == OVERLAY_CATEGORY_FONT &&
                it.isMutable &&
                !it.isFabricated &&
                (it.state == OverlayInfo.STATE_DISABLED || it.state == OverlayInfo.STATE_ENABLED)
        }

    private fun loadFont(packageName: String, systemFonts: Map<String, Typeface>): FontOption? {
        try {
            val appInfo =
                packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
            if (!appInfo.isSystemApp) return null
            val requiredFamilies = appInfo.metaData?.getString(REQUIRED_SYSTEM_FONTS)
            if (
                requiredFamilies != null &&
                requiredFamilies.split(',').any { it.trim() !in systemFonts }
            ) {
                Log.w(TAG, "Skipping font overlay with missing font families: $packageName")
                return null
            }
            val resources = packageManager.getResourcesForApplication(appInfo)
            val headline =
                resources.getString(
                    resources.getIdentifier(CONFIG_HEADLINE_FONT_FAMILY, "string", packageName)
                )
            val body =
                resources.getString(
                    resources.getIdentifier(CONFIG_BODY_FONT_FAMILY, "string", packageName)
                )
            return FontOption(
                packageName,
                appInfo.loadLabel(packageManager).toString(),
                systemFonts[headline] ?: return null,
                systemFonts[body] ?: return null,
            )
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "Font overlay package not found: $packageName", e)
        } catch (e: Resources.NotFoundException) {
            Log.w(TAG, "Font overlay has missing resources: $packageName", e)
        }
        return null
    }

    companion object {
        private const val TAG = "FontPickerRepository"
        private const val REQUIRED_SYSTEM_FONTS = "android.theme.customization.REQUIRED_SYSTEM_FONTS"
    }
}
