package com.recompress.bypass

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

/**
 * Floating translucent overlay Activity that pops up directly on top of TikTok, YouTube,
 * Facebook, Instagram, X, Chrome, or any external app when the user taps Share -> RecompressBypass.
 *
 * Uses an isolated `taskAffinity=""` + `Theme.RecompressBypass.Translucent` so the user stays
 * right inside the source app without switching away or losing scroll position.
 */
class QuickDownloadActivity : ComponentActivity() {

    companion object {
        const val EXTRA_OPTIMIZE_VIDEO_URI = "com.recompress.bypass.EXTRA_OPTIMIZE_VIDEO_URI"
    }

    private val sharedSessionState = mutableStateOf<Pair<Long, String>?>(null)

    private fun ingestShareIntent(intent: Intent?): Boolean {
        val url = extractSharedUrlFromIntent(intent)
        if (!url.isNullOrBlank()) {
            sharedSessionState.value = System.nanoTime() to url
            return true
        }
        return false
    }

    private fun finishOverlay() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun openMainAppToOptimize(savedUri: Uri) {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_OPTIMIZE_VIDEO_URI, savedUri.toString())
        }
        startActivity(launchIntent)
        finishOverlay()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!ingestShareIntent(intent)) {
            val isEn = LanguagePreferences.getLanguage(this) == AppLanguage.EN
            Toast.makeText(
                this,
                if (isEn) "No valid HTTPS video link found." else "Không tìm thấy đường dẫn video hợp lệ.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Ensure zero opaque backdrop behind Compose ModalBottomSheet
        window.setBackgroundDrawableResource(android.R.color.transparent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )

        if (!ingestShareIntent(intent)) {
            val isEn = LanguagePreferences.getLanguage(this) == AppLanguage.EN
            Toast.makeText(
                this,
                if (isEn) "No valid HTTPS video link found." else "Không tìm thấy đường dẫn video hợp lệ.",
                Toast.LENGTH_SHORT
            ).show()
            finishOverlay()
            return
        }

        setContent {
            val session by sharedSessionState
            val currentAppearance = remember { AppearancePreferences.getAppearance(this) }
            val currentLanguage = remember { LanguagePreferences.getLanguage(this) }
            val customThemeConfig = remember { AppearancePreferences.getCustomConfig(this) }
            val liquidGlassSettings = remember { AppearancePreferences.getLiquidGlassSettings(this) }
            val appColors = remember(currentAppearance, customThemeConfig) {
                ThemePalette.forAppearance(currentAppearance, customThemeConfig)
            }
            val strings = remember(currentLanguage) { AppStrings.forLanguage(currentLanguage) }

            CompositionLocalProvider(
                LocalAppColors provides appColors,
                LocalAppLanguage provides currentLanguage,
                LocalLiquidGlassSettings provides liquidGlassSettings
            ) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Color.Transparent,
                        surface = appColors.surface
                    )
                ) {
                    val active = session
                    if (active != null) {
                        key(active.first) {
                            VideoDownloadDialog(
                                strings = strings,
                                initialSharedUrl = active.second,
                                isOverlayMode = true,
                                onDismiss = { finishOverlay() },
                                onOptimizeDownloadedUri = { savedUri ->
                                    openMainAppToOptimize(savedUri)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
