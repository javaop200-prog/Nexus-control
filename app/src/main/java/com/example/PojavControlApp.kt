package com.example

import android.app.Application
import android.util.Log
import com.example.data.AppDatabase
import com.example.data.ProfileRepository
import com.example.data.SettingsRepository
import com.example.input.InputDispatcher
import com.example.input.ShizukuBridge
import com.example.util.LogBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    val database: AppDatabase = AppDatabase.build(application)
    val profileRepository: ProfileRepository = ProfileRepository(database.profileDao(), application)
    val settingsRepository: SettingsRepository = SettingsRepository(application)
    val shizukuBridge: ShizukuBridge = ShizukuBridge(application)
    val inputDispatcher: InputDispatcher = InputDispatcher(shizukuBridge)
}

class PojavControlApp : Application() {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun containerOrNull(): AppContainer? {
        return if (::container.isInitialized) container else null
    }

    override fun onCreate() {
        super.onCreate()
        installUncaughtExceptionHook()
        container = AppContainer(this)
        try {
            container.shizukuBridge.register()
        } catch (e: SecurityException) {
            Log.e(TAG, "Shizuku registration denied on startup", e)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Shizuku binder unavailable on startup", e)
        } catch (e: NullPointerException) {
            Log.e(TAG, "Shizuku registration encountered null state", e)
        } catch (t: Throwable) {
            Log.e(TAG, "Unexpected error initializing Shizuku bridge", t)
        }

        appScope.launch {
            runCatching { container.profileRepository.ensureSeeded() }
                .onFailure { t -> Log.e(TAG, "Failed seeding profiles on startup", t) }
        }
        appScope.launch {
            var lastBackend: com.example.model.InputBackendPreference? = null
            var lastLmbUnlimited: Boolean? = null
            var lastLmbMaxCps: Int? = null
            var lastRmbUnlimited: Boolean? = null
            var lastRmbMaxCps: Int? = null

            container.settingsRepository.settingsFlow
                .catch { t -> Log.e(TAG, "Settings observer error", t) }
                .collectLatest { settings ->
                    try {
                        container.inputDispatcher.backendPreference = settings.preferredBackend
                        if (settings.preferredBackend != lastBackend) {
                            lastBackend = settings.preferredBackend
                            if (settings.preferredBackend == com.example.model.InputBackendPreference.ACCESSIBILITY) {
                                container.shizukuBridge.disconnectOverlaySession()
                            }
                        }
                        if (
                            lastLmbUnlimited != settings.lmbCpsUnlimited ||
                            lastLmbMaxCps != settings.lmbMaxCps ||
                            lastRmbUnlimited != settings.rmbCpsUnlimited ||
                            lastRmbMaxCps != settings.rmbMaxCps
                        ) {
                            lastLmbUnlimited = settings.lmbCpsUnlimited
                            lastLmbMaxCps = settings.lmbMaxCps
                            lastRmbUnlimited = settings.rmbCpsUnlimited
                            lastRmbMaxCps = settings.rmbMaxCps
                            container.inputDispatcher.updateMouseCpsLimits(
                                lmbUnlimited = settings.lmbCpsUnlimited,
                                lmbMaxCps = settings.lmbMaxCps,
                                rmbUnlimited = settings.rmbCpsUnlimited,
                                rmbMaxCps = settings.rmbMaxCps
                            )
                        }
                    } catch (e: SecurityException) {
                        Log.e(TAG, "Permission error applying settings update", e)
                    } catch (e: IllegalStateException) {
                        Log.e(TAG, "Invalid state applying settings update", e)
                    } catch (e: NullPointerException) {
                        Log.e(TAG, "Null state applying settings update", e)
                    }
                }
        }
    }

    private fun installUncaughtExceptionHook() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { LogBuffer.log(throwable) }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        private const val TAG = "PojavControlApp"

        fun from(context: android.content.Context): PojavControlApp {
            return context.applicationContext as PojavControlApp
        }
    }
}
