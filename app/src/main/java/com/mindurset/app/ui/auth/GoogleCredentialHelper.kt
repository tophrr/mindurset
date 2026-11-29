package com.mindurset.app.ui.auth

import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.mindurset.app.domain.auth.AuthErrorCode

sealed interface GoogleIdTokenResult {
    data class Success(val idToken: String) : GoogleIdTokenResult

    data class Failure(val code: AuthErrorCode, val detailCode: String? = null) : GoogleIdTokenResult
}

/**
 * Launches Android Credential Manager for a Google ID token without requiring a compile-time
 * `R.string.default_web_client_id` symbol (which is omitted when `google-services.json` has an
 * empty `oauth_client` list).
 */
object GoogleCredentialHelper {
    private const val TAG = "MindUrSetGoogleAuth"

    suspend fun requestGoogleIdToken(context: Context): GoogleIdTokenResult {
        val webClientId = resolveWebClientId(context)
        if (webClientId.isNullOrBlank()) {
            val detail = "ERROR_GOOGLE_OAUTH_NOT_CONFIGURED: default_web_client_id missing in google-services.json"
            Log.w(TAG, "google sign-in failed: ERROR_GOOGLE_OAUTH_NOT_CONFIGURED")
            return GoogleIdTokenResult.Failure(AuthErrorCode.PROVIDER_DISABLED, detail)
        }

        val option = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(webClientId)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()

        return try {
            val manager = CredentialManager.create(context)
            val response = manager.getCredential(context = context, request = request)
            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleToken = GoogleIdTokenCredential.createFrom(credential.data)
                GoogleIdTokenResult.Success(googleToken.idToken)
            } else {
                Log.w(TAG, "google sign-in failed: unexpected credential type")
                GoogleIdTokenResult.Failure(AuthErrorCode.UNKNOWN)
            }
        } catch (_: GetCredentialCancellationException) {
            GoogleIdTokenResult.Failure(AuthErrorCode.CANCELLED)
        } catch (e: NoCredentialException) {
            Log.w(TAG, "google sign-in failed: NO_CREDENTIAL")
            GoogleIdTokenResult.Failure(AuthErrorCode.INVALID_CREDENTIALS, e.type)
        } catch (e: GetCredentialException) {
            Log.w(TAG, "google sign-in failed: ${e.javaClass.simpleName}")
            GoogleIdTokenResult.Failure(AuthErrorCode.UNKNOWN, e.type)
        } catch (e: Throwable) {
            Log.w(TAG, "google sign-in failed: ${e.javaClass.simpleName}")
            GoogleIdTokenResult.Failure(AuthErrorCode.FIREBASE_UNAVAILABLE)
        }
    }

    internal fun resolveWebClientId(context: Context): String? = runCatching {
        val id = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (id == 0) null else context.getString(id).takeIf { it.isNotBlank() }
    }.getOrNull()
}
