package com.mindurset.app.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Lightweight network capability check. Returns true if connectivity cannot be determined
 * so an auth call still runs and relies on [com.google.firebase.FirebaseNetworkException]
 * for fallback rather than blocking unnecessarily.
 */
fun isNetworkAvailable(context: Context): Boolean = runCatching {
    val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        ?: return@runCatching true
    val network = cm.activeNetwork ?: return@runCatching false
    val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}.getOrDefault(true)
