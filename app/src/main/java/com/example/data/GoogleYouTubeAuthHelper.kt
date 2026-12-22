package com.example.data

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class YouTubeAuthOutcome {
    data class Authorized(val accessToken: String) : YouTubeAuthOutcome()
    data class NeedsConsent(val pendingIntent: PendingIntent) : YouTubeAuthOutcome()
}

object GoogleYouTubeAuthHelper {

    val YOUTUBE_SCOPES = listOf(
        Scope("https://www.googleapis.com/auth/userinfo.email"),
        Scope("https://www.googleapis.com/auth/userinfo.profile"),
        Scope("https://www.googleapis.com/auth/youtube.readonly"),
        Scope("https://www.googleapis.com/auth/youtube")
    )

    /**
     * Uses a single 1-tap Google Identity AuthorizationClient request to get
     * both the user's email/profile and YouTube OAuth2 access token, avoiding
     * CredentialManager double-prompt cancellations on mobile OEM ROMs.
     */
    suspend fun requestYouTubeAuthorization(activity: Activity): YouTubeAuthOutcome {
        val authRequest = AuthorizationRequest.builder()
            .setRequestedScopes(YOUTUBE_SCOPES)
            .build()

        val client = Identity.getAuthorizationClient(activity)
        return suspendCancellableCoroutine { cont ->
            client.authorize(authRequest)
                .addOnSuccessListener { result ->
                    if (result.hasResolution()) {
                        val pendingIntent = result.pendingIntent
                        if (pendingIntent != null) {
                            cont.resume(YouTubeAuthOutcome.NeedsConsent(pendingIntent))
                        } else {
                            cont.resumeWithException(
                                IllegalStateException("Google authorization required consent, but no prompt was provided.")
                            )
                        }
                    } else {
                        val token = result.accessToken
                        if (!token.isNullOrBlank()) {
                            cont.resume(YouTubeAuthOutcome.Authorized(token))
                        } else {
                            cont.resumeWithException(
                                IllegalStateException("No YouTube access token returned.")
                            )
                        }
                    }
                }
                .addOnFailureListener { e ->
                    cont.resumeWithException(IllegalStateException(formatGoogleError(e, activity), e))
                }
        }
    }

    /**
     * Returns an already-authorized OAuth2 access token silently without displaying any UI.
     * Returns null if consent is needed or authorization fails.
     */
    suspend fun tryGetSilentAccessToken(context: Context): String? {
        val authRequest = AuthorizationRequest.builder()
            .setRequestedScopes(YOUTUBE_SCOPES)
            .build()

        val client = Identity.getAuthorizationClient(context)
        return suspendCancellableCoroutine { cont ->
            client.authorize(authRequest)
                .addOnSuccessListener { result ->
                    if (!result.hasResolution()) {
                        cont.resume(result.accessToken?.takeIf { it.isNotBlank() })
                    } else {
                        cont.resume(null)
                    }
                }
                .addOnFailureListener {
                    cont.resume(null)
                }
        }
    }

    fun extractTokenFromConsentResult(activity: Activity, data: Intent?): String {
        return try {
            val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
            result.accessToken?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("YouTube permission was denied or no access token was returned.")
        } catch (e: Exception) {
            throw IllegalStateException(formatGoogleError(e, activity), e)
        }
    }

    fun formatGoogleError(e: Throwable, context: Context? = null): String {
        val pkg = context?.packageName ?: "com.aistudio.loopstreampro.kzvqrm"
        val sha1 = context?.let { AppSigningInfo.getSigningSha1(it) } ?: "UNKNOWN"
        return if (e is ApiException) {
            val rawMsg = e.message.orEmpty()
            when {
                rawMsg.contains("UNREGISTERED_ON_API_CONSOLE", ignoreCase = true) ||
                    e.statusCode == CommonStatusCodes.DEVELOPER_ERROR ->
                    "APK SHA-1 is not registered in Google Cloud OAuth (code ${e.statusCode}).\nPackage: $pkg\nThis APK SHA-1: $sha1\nAdd this exact SHA-1 under Android OAuth Client in Google Cloud Console (or sync debug.keystore.base64 to GitHub)."
                e.statusCode == CommonStatusCodes.CANCELED ->
                    "Google sign-in was cancelled (code 16). Make sure your Gmail is added under Test Users and click Continue."
                e.statusCode == CommonStatusCodes.NETWORK_ERROR ->
                    "Network error during Google sign-in (code 7). Check your internet connection."
                else ->
                    "Google sign-in error (code ${e.statusCode}): ${rawMsg.ifBlank { "Unknown" }}"
            }
        } else {
            val rawMsg = e.message ?: e::class.java.simpleName
            if (rawMsg.contains("UNREGISTERED_ON_API_CONSOLE", ignoreCase = true)) {
                "APK SHA-1 is not registered in Google Cloud OAuth.\nPackage: $pkg\nThis APK SHA-1: $sha1"
            } else {
                rawMsg
            }
        }
    }

    suspend fun clearSession(context: Context) {
        try {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        } catch (_: Exception) {
            // Ignore if no credential state exists
        }
    }
}
