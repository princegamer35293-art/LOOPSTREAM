package com.example.data

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class GoogleSignInAccountInfo(
    val email: String,
    val displayName: String
)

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

    suspend fun signInWithGoogle(activity: Activity, webClientId: String): GoogleSignInAccountInfo {
        val credentialManager = CredentialManager.create(activity)
        val signInOption = GetSignInWithGoogleOption.Builder(webClientId)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        val result = try {
            credentialManager.getCredential(request = request, context = activity)
        } catch (e: GetCredentialCancellationException) {
            throw IllegalStateException("Google sign-in was cancelled.")
        }

        val credential = result.credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
            return GoogleSignInAccountInfo(
                email = googleCred.id,
                displayName = googleCred.displayName ?: googleCred.id.substringBefore("@")
            )
        }
        throw IllegalStateException("Unexpected credential type received from Google Sign-In.")
    }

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
                            cont.resumeWithException(IllegalStateException("Google authorization required consent, but no prompt was provided."))
                        }
                    } else {
                        val token = result.accessToken
                        if (!token.isNullOrBlank()) {
                            cont.resume(YouTubeAuthOutcome.Authorized(token))
                        } else {
                            cont.resumeWithException(IllegalStateException("No YouTube access token returned."))
                        }
                    }
                }
                .addOnFailureListener { e ->
                    cont.resumeWithException(e)
                }
        }
    }

    fun extractTokenFromConsentResult(activity: Activity, data: Intent?): String {
        val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
        return result.accessToken?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("YouTube permission was denied or no access token was returned.")
    }

    suspend fun clearSession(context: Context) {
        try {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        } catch (_: Exception) {
            // Ignore if no credential state exists
        }
    }
}
