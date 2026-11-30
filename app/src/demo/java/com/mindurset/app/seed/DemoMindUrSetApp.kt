package com.mindurset.app.seed

import com.mindurset.app.MindUrSetApp

/**
 * Application class of the `demo` build type only: the release app plus the synthetic seed.
 *
 * Declared in `src/demo/AndroidManifest.xml` with `tools:replace`, so the release APK keeps the plain
 * [MindUrSetApp] and cannot reach this class at all.
 */
class DemoMindUrSetApp : MindUrSetApp() {
    override fun onCreate() {
        super.onCreate()
        DemoAutoSeed.start(this)
    }
}
