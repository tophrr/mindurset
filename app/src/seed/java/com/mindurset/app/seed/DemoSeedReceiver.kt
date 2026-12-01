package com.mindurset.app.seed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.mindurset.app.di.SeedEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Debug-only entry point for the demo history. Declared in `src/debug/AndroidManifest.xml`, so a
 * release build has neither the receiver nor this class.
 *
 * ```bash
 * adb shell am broadcast -n com.mindurset.app/.seed.DemoSeedReceiver \
 *   -a com.mindurset.app.DEBUG_SEED --ez confirm true
 * adb shell am broadcast -n com.mindurset.app/.seed.DemoSeedReceiver \
 *   -a com.mindurset.app.DEBUG_CLEAR --ez confirm true
 * ```
 *
 * The explicit `-n` component is required, not optional. An implicit broadcast by action alone is
 * dropped before it reaches this receiver, because the app targets Android 12 and manifest-declared
 * receivers no longer receive most implicit broadcasts. The first version of this file documented the
 * action-only form, and it silently did nothing on the handset.
 *
 * `confirm=true` is required for the same reason a guard exists: a broadcast without it must not be
 * able to rewrite a handset that someone is using for something else.
 */
class DemoSeedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_SEED && action != ACTION_CLEAR) return
        if (!intent.getBooleanExtra(EXTRA_CONFIRM, false)) {
            Log.w(TAG, "ignored: $action without confirm=true")
            return
        }
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                when (action) {
                    ACTION_SEED -> DemoSeeder.seed(context, anchorMillis = System.currentTimeMillis())

                    ACTION_CLEAR -> {
                        val wiper =
                            EntryPointAccessors.fromApplication(
                                context.applicationContext,
                                SeedEntryPoint::class.java,
                            ).localDataWiper()
                        val result = wiper.wipeAll()
                        Log.i(TAG, "cleared: $result")
                    }
                }
            } catch (error: Exception) {
                Log.e(TAG, "failed: ${error.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_SEED = "com.mindurset.app.DEBUG_SEED"
        const val ACTION_CLEAR = "com.mindurset.app.DEBUG_CLEAR"
        const val EXTRA_CONFIRM = "confirm"
        private const val TAG = "DemoSeed"
    }
}
