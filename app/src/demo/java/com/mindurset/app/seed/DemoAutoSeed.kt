package com.mindurset.app.seed

import android.util.Log
import com.mindurset.app.MindUrSetApp
import com.mindurset.app.di.SeedEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Fills the demo build on its first run, so a demonstration does not open on an empty app.
 *
 * Only the `demo` build type installs this class. It waits for the first session, because a seed
 * before onboarding has no account to attach to, and it refuses to run when check-ins already exist:
 * that keeps it from refilling a device after someone has deliberately cleaned it.
 */
object DemoAutoSeed {
    fun start(app: MindUrSetApp) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            runCatching {
                val deps = EntryPointAccessors.fromApplication(app, SeedEntryPoint::class.java)
                val session = deps.sessionStore().session.filterNotNull().first()
                val existing = deps.checkInRepository().count(session.userId).first()
                if (existing > 0) {
                    Log.i(DemoSeeder.TAG, "auto-seed skipped: $existing check-ins already present")
                    return@runCatching
                }
                DemoSeeder.seed(app, anchorMillis = System.currentTimeMillis())
            }.onFailure { error ->
                Log.e(DemoSeeder.TAG, "auto-seed failed: ${error.javaClass.simpleName}")
            }
        }
    }
}
